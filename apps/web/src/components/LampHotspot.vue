<template>
  <div class="lamp-hot">
    <div ref="hostRef" class="lamp-hot-stage" aria-label="三维灯具热点">
      <p v-if="failed" class="muted lamp-hot-fail">三维预览不可用，请点下方部位或右侧问题条。</p>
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
    <p class="muted lamp-hot-hint">拖转查看；点光点或标签，上面标题和原话跟着换。</p>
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

type Zone = {
  id: string
  label: string
  aspects: string[]
  position: [number, number, number]
}

const ZONES: Zone[] = [
  { id: 'mount', label: '安装', aspects: ['安装'], position: [0.55, 2.52, 0.35] },
  { id: 'shade', label: '外观', aspects: ['外观'], position: [-1.05, 1.45, 0.35] },
  { id: 'light', label: '光源', aspects: ['色温', '亮度', '频闪'], position: [1.05, 1.05, 0.4] },
  { id: 'body', label: '质量', aspects: ['质量'], position: [0.62, 0.15, 0.4] },
  { id: 'service', label: '服务', aspects: ['售后', '物流', '价格'], position: [0, -1.55, 0.25] },
]

type MarkerBundle = {
  root: THREE.Group
  core: THREE.Mesh
  ring: THREE.Mesh
  hit: THREE.Mesh
}

const hostRef = ref<HTMLElement | null>(null)
const failed = ref(false)

let renderer: THREE.WebGLRenderer | null = null
let scene: THREE.Scene | null = null
let camera: THREE.PerspectiveCamera | null = null
let controls: OrbitControls | null = null
let pmrem: THREE.PMREMGenerator | null = null
let envMap: THREE.Texture | null = null
let frame = 0
let beamLight: THREE.PointLight | null = null
let bulbMat: THREE.MeshPhysicalMaterial | null = null
let clock = new THREE.Clock()
const markers = new Map<string, MarkerBundle>()
const raycaster = new THREE.Raycaster()
const pointer = new THREE.Vector2()
let disposed = false
let pointerDown: { x: number; y: number } | null = null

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

function metal(color: string, extras: Partial<THREE.MeshPhysicalMaterialParameters> = {}) {
  return new THREE.MeshPhysicalMaterial({
    color,
    metalness: 0.82,
    roughness: 0.28,
    clearcoat: 0.55,
    clearcoatRoughness: 0.25,
    envMapIntensity: 1.1,
    ...extras,
  })
}

function fabric(color: string) {
  return new THREE.MeshPhysicalMaterial({
    color,
    metalness: 0,
    roughness: 0.78,
    sheen: 1,
    sheenRoughness: 0.55,
    sheenColor: new THREE.Color(color).multiplyScalar(1.05),
    side: THREE.DoubleSide,
    envMapIntensity: 0.35,
  })
}

function shadeProfile() {
  // Lathe：x=半径，y=高度；大口朝下
  return [
    new THREE.Vector2(1.1, 0),
    new THREE.Vector2(1.04, 0.1),
    new THREE.Vector2(0.82, 0.42),
    new THREE.Vector2(0.5, 0.78),
    new THREE.Vector2(0.3, 1.02),
    new THREE.Vector2(0.2, 1.14),
  ]
}

function buildLamp(root: THREE.Group) {
  const cream = cssVar('--surface', '#fdfbf6')
  const paper = cssVar('--surface-2', '#f7f2e8')
  const ink = cssVar('--ink', '#1b2a25')
  const ink2 = cssVar('--ink-2', '#3f4f49')
  const accent = cssVar('--accent', '#1f6a56')
  const warm = cssVar('--warn', '#a8721c')

  const canopy = new THREE.Mesh(new THREE.CylinderGeometry(0.38, 0.42, 0.1, 48), metal(ink2))
  canopy.position.y = 2.62
  canopy.castShadow = true
  root.add(canopy)

  const canopyCap = new THREE.Mesh(new THREE.CylinderGeometry(0.16, 0.16, 0.08, 32), metal(ink, { roughness: 0.22 }))
  canopyCap.position.y = 2.52
  canopyCap.castShadow = true
  root.add(canopyCap)

  const cord = new THREE.Mesh(
    new THREE.CylinderGeometry(0.025, 0.025, 0.78, 16),
    new THREE.MeshPhysicalMaterial({ color: ink2, roughness: 0.9, metalness: 0.05 })
  )
  cord.position.y = 2.08
  cord.castShadow = true
  root.add(cord)

  const shade = new THREE.Mesh(new THREE.LatheGeometry(shadeProfile(), 72), fabric(cream))
  shade.position.y = 0.58
  shade.castShadow = true
  shade.receiveShadow = true
  root.add(shade)

  const shadeInner = new THREE.Mesh(
    new THREE.LatheGeometry(shadeProfile().map((p) => new THREE.Vector2(p.x * 0.96, p.y)), 72),
    new THREE.MeshPhysicalMaterial({
      color: paper,
      side: THREE.BackSide,
      roughness: 0.65,
      metalness: 0,
      emissive: new THREE.Color(warm),
      emissiveIntensity: 0.1,
    })
  )
  shadeInner.position.y = 0.58
  root.add(shadeInner)

  const rim = new THREE.Mesh(
    new THREE.TorusGeometry(1.08, 0.026, 16, 80),
    metal(ink2, { metalness: 0.7, roughness: 0.32 })
  )
  rim.rotation.x = Math.PI / 2
  rim.position.y = 0.58
  rim.castShadow = true
  root.add(rim)

  bulbMat = new THREE.MeshPhysicalMaterial({
    color: '#fff6e8',
    emissive: new THREE.Color(warm),
    emissiveIntensity: 0.7,
    roughness: 0.2,
    metalness: 0,
    transmission: 0.35,
    thickness: 0.4,
    transparent: true,
    opacity: 0.95,
  })
  const bulb = new THREE.Mesh(new THREE.SphereGeometry(0.26, 48, 32), bulbMat)
  bulb.position.y = 1.12
  bulb.castShadow = false
  root.add(bulb)

  const filament = new THREE.Mesh(
    new THREE.TorusGeometry(0.07, 0.012, 10, 24),
    new THREE.MeshBasicMaterial({ color: '#ffd39a' })
  )
  filament.position.y = 1.12
  filament.rotation.x = Math.PI / 2
  root.add(filament)

  const socket = new THREE.Mesh(new THREE.CylinderGeometry(0.12, 0.14, 0.18, 32), metal(ink, { roughness: 0.35 }))
  socket.position.y = 1.38
  socket.castShadow = true
  root.add(socket)

  const stem = new THREE.Mesh(
    new THREE.CylinderGeometry(0.16, 0.2, 0.78, 40),
    metal(ink2, { metalness: 0.75, roughness: 0.3 })
  )
  stem.position.y = 0.28
  stem.castShadow = true
  root.add(stem)

  const collar = new THREE.Mesh(
    new THREE.CylinderGeometry(0.28, 0.24, 0.14, 40),
    metal(accent, { metalness: 0.55, roughness: 0.35 })
  )
  collar.position.y = -0.18
  collar.castShadow = true
  root.add(collar)

  const baseRing = new THREE.Mesh(
    new THREE.TorusGeometry(0.32, 0.035, 14, 48),
    metal(ink, { roughness: 0.4 })
  )
  baseRing.rotation.x = Math.PI / 2
  baseRing.position.y = -0.28
  baseRing.castShadow = true
  root.add(baseRing)

  const ground = new THREE.Mesh(
    new THREE.CircleGeometry(2.4, 64),
    new THREE.MeshPhysicalMaterial({
      color: cssVar('--surface-2', '#f7f2e8'),
      roughness: 0.92,
      metalness: 0,
      envMapIntensity: 0.2,
    })
  )
  ground.rotation.x = -Math.PI / 2
  ground.position.y = -1.72
  ground.receiveShadow = true
  root.add(ground)

  const servicePad = new THREE.Mesh(
    new THREE.RingGeometry(0.55, 0.95, 48),
    new THREE.MeshBasicMaterial({
      color: cssVar('--line-strong', '#b8c0b8'),
      transparent: true,
      opacity: 0.35,
      side: THREE.DoubleSide,
    })
  )
  servicePad.rotation.x = -Math.PI / 2
  servicePad.position.y = -1.705
  root.add(servicePad)

  beamLight = new THREE.PointLight(warm, 2.4, 8, 1.6)
  beamLight.position.set(0, 1.05, 0)
  beamLight.castShadow = true
  beamLight.shadow.mapSize.set(1024, 1024)
  beamLight.shadow.bias = -0.002
  root.add(beamLight)

  const soft = new THREE.Color(cssVar('--ink-soft', '#6f7c74'))
  for (const zone of ZONES) {
    const group = new THREE.Group()
    group.position.set(...zone.position)

    const core = new THREE.Mesh(
      new THREE.SphereGeometry(0.07, 24, 18),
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
      new THREE.TorusGeometry(0.13, 0.016, 12, 36),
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
    ring.lookAt(0, zone.position[1], 4)
    const hit = new THREE.Mesh(
      new THREE.SphereGeometry(0.22, 16, 12),
      new THREE.MeshBasicMaterial({ transparent: true, opacity: 0, depthWrite: false })
    )
    hit.userData.zoneId = zone.id
    group.add(core, ring, hit)
    group.userData.zoneId = zone.id
    root.add(group)
    markers.set(zone.id, { root: group, core, ring, hit })
  }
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
    bundle.root.visible = true
    if (spot.id === 'light' && (spot.active || spot.picked)) lightOn = true
  }
  if (beamLight) beamLight.intensity = lightOn ? 3.2 : 1.4
  if (bulbMat) bulbMat.emissiveIntensity = lightOn ? 1.15 : 0.45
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
  bulbMat = null
  markers.clear()
}

function boot() {
  const host = hostRef.value
  if (!host) return
  try {
    scene = new THREE.Scene()
    const bg = cssVar('--surface-2', '#f7f2e8')
    scene.background = new THREE.Color(bg)
    scene.fog = new THREE.Fog(bg, 7.5, 14)

    camera = new THREE.PerspectiveCamera(32, 1, 0.1, 40)
    camera.position.set(3.1, 1.55, 3.8)

    renderer = new THREE.WebGLRenderer({ antialias: true, alpha: false, powerPreference: 'high-performance' })
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2))
    renderer.outputColorSpace = THREE.SRGBColorSpace
    renderer.toneMapping = THREE.ACESFilmicToneMapping
    renderer.toneMappingExposure = 1.05
    renderer.shadowMap.enabled = true
    renderer.shadowMap.type = THREE.PCFSoftShadowMap
    host.appendChild(renderer.domElement)

    pmrem = new THREE.PMREMGenerator(renderer)
    envMap = pmrem.fromScene(new RoomEnvironment(), 0.04).texture
    scene.environment = envMap

    controls = new OrbitControls(camera, renderer.domElement)
    controls.enablePan = false
    controls.minDistance = 3.6
    controls.maxDistance = 7.2
    controls.minPolarAngle = Math.PI * 0.3
    controls.maxPolarAngle = Math.PI * 0.58
    controls.target.set(0, 0.75, 0)
    controls.enableDamping = true
    controls.dampingFactor = 0.05
    controls.autoRotate = true
    controls.autoRotateSpeed = 0.4
    controls.addEventListener('start', () => {
      if (controls) controls.autoRotate = false
    })

    const hemi = new THREE.HemisphereLight('#fffaf2', '#8a9188', 0.55)
    scene.add(hemi)

    const key = new THREE.DirectionalLight('#ffffff', 1.35)
    key.position.set(3.5, 6.2, 2.8)
    key.castShadow = true
    key.shadow.mapSize.set(2048, 2048)
    key.shadow.camera.near = 1
    key.shadow.camera.far = 16
    key.shadow.camera.left = -4
    key.shadow.camera.right = 4
    key.shadow.camera.top = 4
    key.shadow.camera.bottom = -4
    key.shadow.bias = -0.0002
    key.shadow.normalBias = 0.02
    scene.add(key)

    const fill = new THREE.DirectionalLight(cssVar('--accent-wash', '#e8f0ec'), 0.55)
    fill.position.set(-3.2, 2.2, -2.4)
    scene.add(fill)

    const rimLight = new THREE.DirectionalLight('#ffe8c8', 0.35)
    rimLight.position.set(-1.5, 1.2, 4)
    scene.add(rimLight)

    const lamp = new THREE.Group()
    buildLamp(lamp)
    scene.add(lamp)

    syncMarkers()
    resize()
    renderer.domElement.addEventListener('pointerdown', onPointerDown)
    renderer.domElement.addEventListener('pointerup', onPointerUp)
    disposed = false
    clock.start()
    animate()
  } catch {
    failed.value = true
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
