<template>
  <div class="lamp-hot">
    <div ref="hostRef" class="lamp-hot-stage" aria-label="三维灯具热点">
      <p v-if="loading" class="muted lamp-hot-fail">正在加载产品模型…</p>
      <p v-else-if="failed" class="muted lamp-hot-fail">三维预览不可用，请点下方部位或右侧问题条。</p>
    </div>
    <div class="lamp-hot-legend">
      <button
        v-for="spot in spots"
        :key="spot.id"
        type="button"
        class="lamp-chip"
        :class="{ 'is-on': spot.active, 'is-dim': !spot.count, 'is-picked': spot.picked }"
        :disabled="!spot.count"
        @click="emitPick(spot)"
      >
        <i class="lamp-chip-dot" aria-hidden="true" />
        <span>{{ spot.label }}</span>
        <em v-if="spot.count">{{ spot.count }}</em>
      </button>
    </div>
    <p class="muted lamp-hot-hint">贴顶真模可拖转仰视；点光点或标签，上面标题和原话跟着换。</p>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import * as THREE from 'three'
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js'
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js'

type Issue = { key: string; name?: string; aspect?: string; count?: number; title?: string; quote?: string }

const props = defineProps<{
  issues: Issue[]
  activeKey?: string
  activeAspect?: string
}>()

const emit = defineEmits<{
  pick: [item: Issue]
}>()

type ZoneDef = {
  id: string
  label: string
  aspects: string[]
  /** 相对包围盒的归一化锚点：x/z ∈ [-1,1]，y ∈ [0,1] 自下而上 */
  anchor: { x: number; y: number; z: number }
}

const ZONES: ZoneDef[] = [
  { id: 'mount', label: '安装', aspects: ['安装'], anchor: { x: 0.08, y: 0.92, z: 0.82 } },
  { id: 'shade', label: '外观', aspects: ['外观'], anchor: { x: -0.9, y: 0.4, z: 0.08 } },
  { id: 'light', label: '光源', aspects: ['色温', '亮度', '频闪'], anchor: { x: 0.02, y: 0.12, z: 0.02 } },
  { id: 'body', label: '质量', aspects: ['质量'], anchor: { x: 0.88, y: 0.45, z: -0.12 } },
  { id: 'service', label: '服务', aspects: ['售后', '物流', '价格'], anchor: { x: -0.22, y: 0.18, z: -0.86 } },
]

type MarkerBundle = {
  root: THREE.Group
  core: THREE.Mesh
  ring: THREE.Mesh
  hit: THREE.Mesh
}

const hostRef = ref<HTMLElement | null>(null)
const failed = ref(false)
const loading = ref(true)

let renderer: THREE.WebGLRenderer | null = null
let scene: THREE.Scene | null = null
let camera: THREE.PerspectiveCamera | null = null
let controls: OrbitControls | null = null
let pmrem: THREE.PMREMGenerator | null = null
let envMap: THREE.Texture | null = null
let frame = 0
let beamLight: THREE.PointLight | null = null
let clock = new THREE.Clock()
const markers = new Map<string, MarkerBundle>()
const raycaster = new THREE.Raycaster()
const pointer = new THREE.Vector2()
let disposed = false
let pointerDown: { x: number; y: number } | null = null
let lampRoot: THREE.Object3D | null = null

function cssVar(name: string, fallback: string) {
  if (typeof window === 'undefined') return fallback
  const value = getComputedStyle(document.documentElement).getPropertyValue(name).trim()
  return value || fallback
}

function bestIssue(aspects: string[]) {
  const set = new Set(aspects)
  let best: Issue | null = null
  for (const row of props.issues || []) {
    const aspect = (row.aspect || row.name || '').trim()
    if (!set.has(aspect)) continue
    if (!best || (Number(row.count) || 0) > (Number(best.count) || 0)) best = row
  }
  return best
}

const spots = computed(() =>
  ZONES.map((zone) => {
    const issue = bestIssue(zone.aspects)
    const count = Number(issue?.count) || 0
    const picked = Boolean(
      issue && (
        issue.key === props.activeKey
        || (props.activeAspect && zone.aspects.includes(props.activeAspect))
      )
    )
    return { ...zone, count, active: count > 0, picked, issue }
  })
)

function emitPick(spot: { issue?: Issue | null; count: number }) {
  if (spot.issue && spot.count) emit('pick', spot.issue)
}

function placeMarkers(box: THREE.Box3) {
  const size = new THREE.Vector3()
  const center = new THREE.Vector3()
  box.getSize(size)
  box.getCenter(center)
  const soft = new THREE.Color(cssVar('--ink-soft', '#6f7c74'))
  const markR = Math.max(Math.max(size.x, size.z) * 0.018, 0.012)
  for (const zone of ZONES) {
    const group = new THREE.Group()
    const x = center.x + zone.anchor.x * size.x * 0.46
    const y = box.min.y - markR * 0.35
    const z = center.z + zone.anchor.z * size.z * 0.46
    group.position.set(x, y, z)

    const core = new THREE.Mesh(
      new THREE.SphereGeometry(markR * 0.55, 20, 14),
      new THREE.MeshPhysicalMaterial({
        color: soft,
        emissive: soft,
        emissiveIntensity: 0.35,
        roughness: 0.3,
        metalness: 0.05,
        transparent: true,
        opacity: 0.95,
      })
    )
    const ring = new THREE.Mesh(
      new THREE.RingGeometry(markR * 1.15, markR * 1.55, 32),
      new THREE.MeshBasicMaterial({
        color: soft,
        transparent: true,
        opacity: 0.9,
        side: THREE.DoubleSide,
        depthWrite: false,
      })
    )
    ring.rotation.x = Math.PI / 2
    const hit = new THREE.Mesh(
      new THREE.SphereGeometry(markR * 2.6, 16, 12),
      new THREE.MeshBasicMaterial({ transparent: true, opacity: 0, depthWrite: false })
    )
    hit.userData.zoneId = zone.id
    group.add(core, ring, hit)
    group.userData.zoneId = zone.id
    scene?.add(group)
    markers.set(zone.id, { root: group, core, ring, hit })
  }
}

function fitCamera(box: THREE.Box3) {
  if (!camera || !controls) return
  const size = new THREE.Vector3()
  const center = new THREE.Vector3()
  box.getSize(size)
  box.getCenter(center)
  const span = Math.max(size.x, size.z, 0.4)
  const dist = span * 1.85
  // 仰视贴顶灯：机位偏低、略偏侧
  camera.position.set(center.x + dist * 0.45, center.y - dist * 0.55, center.z + dist * 0.95)
  controls.target.set(center.x, center.y - size.y * 0.1, center.z)
  controls.minDistance = span * 1.15
  controls.maxDistance = span * 3.6
  controls.update()
}

function syncMarkers() {
  const neg = new THREE.Color(cssVar('--neg', '#b0402f'))
  const accent = new THREE.Color(cssVar('--accent', '#1f6a56'))
  const soft = new THREE.Color(cssVar('--ink-soft', '#6f7c74'))
  let lightOn = false
  for (const spot of spots.value) {
    const bundle = markers.get(spot.id)
    if (!bundle) continue
    const coreMat = bundle.core.material as THREE.MeshPhysicalMaterial
    const ringMat = bundle.ring.material as THREE.MeshBasicMaterial
    let color = soft
    let intensity = 0.12
    let scale = 0.92
    if (spot.picked) {
      color = accent
      intensity = 0.75
      scale = 1.28
    } else if (spot.active) {
      color = neg
      intensity = 0.55
      scale = 1.12
    }
    coreMat.color.copy(color)
    coreMat.emissive.copy(color)
    coreMat.emissiveIntensity = intensity
    ringMat.color.copy(color)
    ringMat.opacity = spot.picked || spot.active ? 0.95 : 0.55
    bundle.root.scale.setScalar(scale)
    if (spot.id === 'light' && (spot.active || spot.picked)) lightOn = true
  }
  if (beamLight) beamLight.intensity = lightOn ? 2.6 : 1.1
}

function onPointerDown(event: PointerEvent) {
  pointerDown = { x: event.clientX, y: event.clientY }
}

function onPointerUp(event: PointerEvent) {
  if (!pointerDown || !renderer || !camera || !hostRef.value) {
    pointerDown = null
    return
  }
  const moved = Math.hypot(event.clientX - pointerDown.x, event.clientY - pointerDown.y)
  pointerDown = null
  if (moved > 6) return
  const rect = hostRef.value.getBoundingClientRect()
  if (!rect.width || !rect.height) return
  pointer.x = ((event.clientX - rect.left) / rect.width) * 2 - 1
  pointer.y = -((event.clientY - rect.top) / rect.height) * 2 + 1
  raycaster.setFromCamera(pointer, camera)
  const hits = raycaster.intersectObjects(
    [...markers.values()].map((row) => row.hit),
    false
  )
  if (!hits.length) return
  const zoneId = String(hits[0].object.userData.zoneId || '')
  const spot = spots.value.find((row) => row.id === zoneId)
  if (spot) emitPick(spot)
}

function resize() {
  if (!renderer || !camera || !hostRef.value) return
  const width = hostRef.value.clientWidth || 280
  const height = hostRef.value.clientHeight || 320
  camera.aspect = width / height
  camera.updateProjectionMatrix()
  renderer.setSize(width, height, false)
}

function animate() {
  if (disposed) return
  frame = requestAnimationFrame(animate)
  const t = clock.getElapsedTime()
  for (const spot of spots.value) {
    const bundle = markers.get(spot.id)
    if (!bundle) continue
    if (spot.picked || spot.active) {
      const pulse = 1 + Math.sin(t * 2.6) * 0.04
      bundle.ring.scale.setScalar(pulse)
      bundle.ring.rotation.z = t * 0.35
    } else {
      bundle.ring.scale.setScalar(1)
    }
  }
  if (lampRoot) lampRoot.rotation.y = Math.sin(t * 0.15) * 0.04
  controls?.update()
  if (renderer && scene && camera) renderer.render(scene, camera)
}

function disposeScene() {
  disposed = true
  cancelAnimationFrame(frame)
  const canvas = renderer?.domElement
  canvas?.removeEventListener('pointerdown', onPointerDown)
  canvas?.removeEventListener('pointerup', onPointerUp)
  controls?.dispose()
  controls = null
  envMap?.dispose()
  envMap = null
  pmrem?.dispose()
  pmrem = null
  if (renderer) {
    renderer.dispose()
    renderer.domElement.remove()
    renderer = null
  }
  scene = null
  camera = null
  beamLight = null
  lampRoot = null
  markers.clear()
}

/** 客厅圆形超薄吸顶灯：白亚克力罩 + 香槟金属圈。形态对齐欧普、雷士常见客厅灯，不使用品牌模型。 */
function buildPanelLamp() {
  const group = new THREE.Group()
  const housing = new THREE.MeshPhysicalMaterial({
    color: '#f3f0e8',
    roughness: 0.38,
    metalness: 0.22,
    clearcoat: 0.18,
    clearcoatRoughness: 0.4,
  })
  const metal = new THREE.MeshPhysicalMaterial({
    color: '#c6b294',
    roughness: 0.26,
    metalness: 0.92,
    clearcoat: 0.45,
    clearcoatRoughness: 0.22,
  })
  const diffuser = new THREE.MeshPhysicalMaterial({
    color: '#fff7ee',
    emissive: new THREE.Color('#ffe7c2'),
    emissiveIntensity: 1.05,
    roughness: 0.58,
    metalness: 0,
  })
  const plate = new THREE.Mesh(new THREE.CylinderGeometry(0.34, 0.34, 0.012, 64), housing)
  plate.position.y = -0.006
  const can = new THREE.Mesh(new THREE.CylinderGeometry(0.5, 0.488, 0.042, 96), housing)
  can.position.y = -0.028
  const bezel = new THREE.Mesh(new THREE.TorusGeometry(0.486, 0.016, 20, 128), metal)
  bezel.rotation.x = Math.PI / 2
  bezel.position.y = -0.046
  const face = new THREE.Mesh(new THREE.CylinderGeometry(0.45, 0.45, 0.008, 96), diffuser)
  face.position.y = -0.044
  const guide = new THREE.Mesh(
    new THREE.TorusGeometry(0.4, 0.0035, 10, 96),
    new THREE.MeshPhysicalMaterial({
      color: '#fff4df',
      emissive: new THREE.Color('#ffe1b0'),
      emissiveIntensity: 0.7,
      roughness: 0.4,
      metalness: 0.1,
    })
  )
  guide.rotation.x = Math.PI / 2
  guide.position.y = -0.05
  const cap = new THREE.Mesh(new THREE.CylinderGeometry(0.028, 0.028, 0.006, 32), metal)
  cap.position.y = -0.05
  group.add(plate, can, bezel, face, guide, cap)
  group.traverse((obj) => {
    const mesh = obj as THREE.Mesh
    if (!mesh.isMesh) return
    mesh.castShadow = true
    mesh.receiveShadow = true
  })
  return group
}

function boot() {
  const host = hostRef.value
  if (!host) return
  try {
    scene = new THREE.Scene()
    const bg = cssVar('--surface-2', '#f7f2e8')
    scene.background = new THREE.Color(bg)
    scene.fog = new THREE.Fog(bg, 4.5, 10)

    camera = new THREE.PerspectiveCamera(34, 1, 0.01, 40)
    camera.position.set(1.2, -0.6, 1.8)

    renderer = new THREE.WebGLRenderer({ antialias: true, alpha: false, powerPreference: 'high-performance' })
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2))
    renderer.outputColorSpace = THREE.SRGBColorSpace
    renderer.toneMapping = THREE.ACESFilmicToneMapping
    renderer.toneMappingExposure = 1.12
    renderer.shadowMap.enabled = true
    renderer.shadowMap.type = THREE.PCFSoftShadowMap
    host.appendChild(renderer.domElement)

    pmrem = new THREE.PMREMGenerator(renderer)
    envMap = pmrem.fromScene(new RoomEnvironment(), 0.04).texture
    scene.environment = envMap

    controls = new OrbitControls(camera, renderer.domElement)
    controls.enablePan = false
    controls.enableDamping = true
    controls.dampingFactor = 0.05
    controls.autoRotate = true
    controls.autoRotateSpeed = 0.4
    // 允许从下方仰视吸顶灯
    controls.minPolarAngle = Math.PI * 0.35
    controls.maxPolarAngle = Math.PI * 0.92
    controls.addEventListener('start', () => {
      if (controls) controls.autoRotate = false
    })

    const hemi = new THREE.HemisphereLight('#fffaf2', '#8a9188', 0.55)
    scene.add(hemi)
    const key = new THREE.DirectionalLight('#ffffff', 1.25)
    key.position.set(1.8, 2.2, 2.4)
    key.castShadow = true
    key.shadow.mapSize.set(2048, 2048)
    key.shadow.bias = -0.0002
    scene.add(key)
    const fill = new THREE.DirectionalLight(cssVar('--accent-wash', '#e8f0ec'), 0.55)
    fill.position.set(-2.2, 0.4, -1.4)
    scene.add(fill)

    beamLight = new THREE.PointLight(cssVar('--warn', '#a8721c'), 1.4, 5, 1.6)
    beamLight.castShadow = true
    scene.add(beamLight)

    // 天花板：吸顶灯贴在上方
    const ceiling = new THREE.Mesh(
      new THREE.CircleGeometry(1.8, 64),
      new THREE.MeshPhysicalMaterial({
        color: cssVar('--surface', '#fffdf8'),
        roughness: 0.94,
        metalness: 0,
        side: THREE.DoubleSide,
      })
    )
    ceiling.rotation.x = Math.PI / 2
    ceiling.receiveShadow = true
    scene.add(ceiling)

    resize()
    renderer.domElement.addEventListener('pointerdown', onPointerDown)
    renderer.domElement.addEventListener('pointerup', onPointerUp)
    disposed = false
    clock.start()
    animate()

    const model = buildPanelLamp()
    const box = new THREE.Box3().setFromObject(model)
    const size = new THREE.Vector3()
    box.getSize(size)
    const target = 1.45
    const scale = target / Math.max(size.x, size.z, 0.001)
    model.scale.setScalar(scale)
    const scaled = new THREE.Box3().setFromObject(model)
    const center = new THREE.Vector3()
    scaled.getCenter(center)
    model.position.sub(center)
    const after = new THREE.Box3().setFromObject(model)
    model.position.y -= after.max.y
    ceiling.position.y = 0.002
    const finalBox = new THREE.Box3().setFromObject(model)
    beamLight.position.set(0, finalBox.min.y - 0.08, 0)
    scene.add(model)
    lampRoot = model
    placeMarkers(finalBox)
    fitCamera(finalBox)
    syncMarkers()
    loading.value = false
  } catch {
    failed.value = true
    loading.value = false
    disposeScene()
  }
}

onMounted(() => {
  boot()
  window.addEventListener('resize', resize)
})

onUnmounted(() => {
  window.removeEventListener('resize', resize)
  disposeScene()
})

watch(spots, () => syncMarkers(), { deep: true })
</script>
