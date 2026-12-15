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
import { GLTFLoader } from 'three/examples/jsm/loaders/GLTFLoader.js'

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
  { id: 'mount', label: '安装', aspects: ['安装'], anchor: { x: 0.05, y: 0.98, z: 0.15 } },
  { id: 'shade', label: '外观', aspects: ['外观'], anchor: { x: -0.92, y: 0.55, z: 0.2 } },
  { id: 'light', label: '光源', aspects: ['色温', '亮度', '频闪'], anchor: { x: 0.15, y: 0.08, z: 0.55 } },
  { id: 'body', label: '质量', aspects: ['质量'], anchor: { x: 0.88, y: 0.62, z: 0.25 } },
  { id: 'service', label: '服务', aspects: ['售后', '物流', '价格'], anchor: { x: -0.35, y: 0.12, z: -0.75 } },
]

const MODEL_URL = '/models/ceiling-lamp/flush-mount-ceiling-light.glb'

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
  const markR = Math.max(Math.max(size.x, size.z) * 0.028, 0.018)
  for (const zone of ZONES) {
    const group = new THREE.Group()
    const x = center.x + zone.anchor.x * size.x * 0.52
    const y = box.min.y + zone.anchor.y * Math.max(size.y, 0.08)
    const z = center.z + zone.anchor.z * size.z * 0.52
    group.position.set(x, y, z)

    const core = new THREE.Mesh(
      new THREE.SphereGeometry(markR, 24, 18),
      new THREE.MeshPhysicalMaterial({
        color: soft,
        emissive: soft,
        emissiveIntensity: 0.2,
        roughness: 0.25,
        metalness: 0.1,
        transparent: true,
        opacity: 0.95,
      })
    )
    const ring = new THREE.Mesh(
      new THREE.TorusGeometry(markR * 1.75, markR * 0.22, 12, 36),
      new THREE.MeshPhysicalMaterial({
        color: soft,
        emissive: soft,
        emissiveIntensity: 0.15,
        roughness: 0.35,
        metalness: 0.2,
        transparent: true,
        opacity: 0.85,
      })
    )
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
    const ringMat = bundle.ring.material as THREE.MeshPhysicalMaterial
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
    ringMat.emissive.copy(color)
    ringMat.emissiveIntensity = intensity * 0.7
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

function prepareModel(root: THREE.Object3D) {
  root.traverse((obj) => {
    const mesh = obj as THREE.Mesh
    if (!mesh.isMesh) return
    mesh.castShadow = true
    mesh.receiveShadow = true
    const mats = Array.isArray(mesh.material) ? mesh.material : [mesh.material]
    for (const mat of mats) {
      const m = mat as THREE.MeshStandardMaterial
      if (m && 'envMapIntensity' in m) m.envMapIntensity = 1.05
    }
  })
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

    const loader = new GLTFLoader()
    loader.load(
      MODEL_URL,
      (gltf) => {
        if (disposed || !scene) return
        const model = gltf.scene
        prepareModel(model)
        const box = new THREE.Box3().setFromObject(model)
        const size = new THREE.Vector3()
        box.getSize(size)
        // 按盘径放大，贴顶矮罩
        const target = 1.45
        const scale = target / Math.max(size.x, size.z, 0.001)
        model.scale.setScalar(scale)
        const scaled = new THREE.Box3().setFromObject(model)
        const center = new THREE.Vector3()
        scaled.getCenter(center)
        model.position.sub(center)
        // 顶面贴天花
        const after = new THREE.Box3().setFromObject(model)
        model.position.y -= after.max.y
        ceiling.position.y = 0.002
        const finalBox = new THREE.Box3().setFromObject(model)
        beamLight!.position.set(0, finalBox.min.y - 0.08, 0)
        scene.add(model)
        lampRoot = model
        placeMarkers(finalBox)
        fitCamera(finalBox)
        syncMarkers()
        loading.value = false
      },
      undefined,
      () => {
        failed.value = true
        loading.value = false
      }
    )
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
