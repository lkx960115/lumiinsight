<template>
  <div>
    <div class="page-head">
      <div>
        <h2>商品</h2>
        <p class="muted">
          先选项目，再按关键词查出各平台商品ID。亚马逊可按关键词查。核对标题和店铺后填入本品或竞品。已有详情链接可直接取出，不调用接口。同一平台同一关键词再查，先用本地已保存结果。第一次查找按该平台接口单价计费，失败不记花费。
        </p>
      </div>
      <div class="page-actions">
        <el-button v-if="project" text @click="router.push(`/app/projects/${projectId}`)">返回项目</el-button>
        <el-button type="primary" :disabled="searching || !project" @click="search(1)">查找</el-button>
      </div>
    </div>

    <div class="product-section">
      <div class="section-head">
        <h3>已填入</h3>
      </div>
      <div class="panel">
        <div class="toolbar">
          <el-select
            v-model="projectId"
            filterable
            placeholder="选择项目"
            style="width: 280px"
            @change="onProjectChange"
          >
            <el-option v-for="row in projects" :key="row.id" :label="projectOption(row)" :value="row.id" />
          </el-select>
        </div>
        <el-table :data="filledRows" empty-text="还没有商品ID。先选项目，再查找或从详情链接取出。">
          <el-table-column label="对象" min-width="180">
            <template #default="{ row }">{{ row.name }}</template>
          </el-table-column>
          <el-table-column label="平台" min-width="100">
            <template #default="{ row }">{{ platformLabel(row.platform) }}</template>
          </el-table-column>
          <el-table-column label="商品ID" min-width="160">
            <template #default="{ row }">
              {{ displayProductId(row.platform, row.productId) }}
              <p v-if="row.platform === 'xiaohongshu'" class="cell-note">笔记号，用来拉笔记评论</p>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <div class="product-section">
      <div class="section-head">
        <h3>按关键词查找</h3>
      </div>
      <div class="panel">
        <div class="toolbar">
          <el-select v-model="platform" placeholder="平台" style="width: 140px">
            <el-option v-for="code in platforms" :key="code" :label="platformLabel(code)" :value="code" />
          </el-select>
          <el-input
            v-model="keyword"
            clearable
            placeholder="品牌、型号或笔记关键词"
            style="width: 280px"
            @keyup.enter="search(1)"
          />
        </div>
        <p v-if="searchHint" class="muted">{{ searchHint }}</p>
        <el-table :data="hits" v-loading="searching" :empty-text="hitEmpty">
          <el-table-column label="商品" min-width="240">
            <template #default="{ row }">
              {{ row.title }}
              <p v-if="platform === 'xiaohongshu'" class="cell-note">笔记号 {{ row.productId }}</p>
              <p v-else class="cell-note">商品ID {{ displayProductId(row.platform || platform, row.productId) }}</p>
            </template>
          </el-table-column>
          <el-table-column :label="platform === 'xiaohongshu' ? '作者' : '店铺'" min-width="140">
            <template #default="{ row }">{{ row.shopName || '—' }}</template>
          </el-table-column>
          <el-table-column label="价格" min-width="88">
            <template #default="{ row }">{{ row.price || '—' }}</template>
          </el-table-column>
          <el-table-column label="状态" min-width="140">
            <template #default="{ row }">
              <span class="status-text" :class="{ 'is-ok': filledLabel(row) !== '未填入' }">{{ filledLabel(row) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="168">
            <template #default="{ row }">
              <div class="row-actions">
                <el-button v-permission="'project:edit'" text @click="fillMain(row)">填入本品</el-button>
                <el-button v-permission="'project:edit'" text @click="openRival(row)">填入竞品</el-button>
              </div>
            </template>
          </el-table-column>
        </el-table>
        <div v-if="hasMore" class="toolbar">
          <el-button text :disabled="searching" @click="search(page + 1)">下一页</el-button>
        </div>
      </div>
    </div>

    <div class="product-section">
      <div class="section-head">
        <h3>从链接取号</h3>
      </div>
      <div class="panel">
        <div class="toolbar">
          <el-input
            v-model="detailUrl"
            clearable
            placeholder="贴京东、淘宝、抖音、小红书或亚马逊详情链接"
            style="width: 420px"
            @keyup.enter="parseUrl"
          />
          <el-button :disabled="parsing" @click="parseUrl">取出编号</el-button>
        </div>
        <el-table :data="parsedRows" empty-text="还没有从链接取出编号。贴详情页地址后点取出编号。">
          <el-table-column label="商品" min-width="220">
            <template #default="{ row }">
              {{ row.note }}
              <p class="cell-note">{{ displayProductId(row.platform, row.productId) }}</p>
            </template>
          </el-table-column>
          <el-table-column label="平台" min-width="100">
            <template #default="{ row }">{{ platformLabel(row.platform) }}</template>
          </el-table-column>
          <el-table-column label="状态" min-width="140">
            <template #default="{ row }">
              <span class="status-text">{{ filledLabel(row) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="168">
            <template #default="{ row }">
              <div class="row-actions">
                <el-button v-permission="'project:edit'" text @click="fillMain(row)">填入本品</el-button>
                <el-button v-permission="'project:edit'" text @click="openRival(row)">填入竞品</el-button>
              </div>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <el-dialog v-model="rivalVisible" title="填入竞品" width="480px">
      <el-form label-width="90px">
        <el-form-item label="竞品名称">
          <el-select
            v-model="rivalName"
            filterable
            allow-create
            default-first-option
            placeholder="选已有竞品，或填写新名称"
            style="width: 100%"
          >
            <el-option v-for="name in competitorNames" :key="name" :label="name" :value="name" />
          </el-select>
        </el-form-item>
        <el-form-item label="商品ID">
          <el-input :model-value="pending?.productId || ''" disabled />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="rivalVisible = false">取消</el-button>
        <el-button type="primary" :disabled="filling" @click="fillRival">填入</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import http from '@/api/http'
import { platformLabel } from '@/utils/labels'

const route = useRoute()
const router = useRouter()
const projects = ref<any[]>([])
const projectId = ref<number | null>(null)
const project = ref<any>(null)
const platform = ref('jd')
const keyword = ref('')
const detailUrl = ref('')
const hits = ref<any[]>([])
const parsedRows = ref<any[]>([])
const searching = ref(false)
const parsing = ref(false)
const filling = ref(false)
const searched = ref(false)
const page = ref(1)
const hasMore = ref(false)
const nextSearchId = ref('')
const searchHint = ref('')
const rivalVisible = ref(false)
const rivalName = ref('')
const pending = ref<any>(null)

const platforms = computed(() => ['jd', 'taobao', 'douyin', 'xiaohongshu', 'amazon'])

function displayProductId(_platform?: string, productId?: string) {
  return productId || ''
}
const competitorNames = computed(() => {
  const rows = project.value?.competitors
  return Array.isArray(rows) ? rows.filter(Boolean) : []
})
const filledRows = computed(() => {
  const rows: { name: string; platform: string; productId: string }[] = []
  const own = project.value?.channelProducts || {}
  for (const code of platforms.value) {
    if (own[code]) rows.push({ name: '本品', platform: code, productId: own[code] })
  }
  const rivals = project.value?.competitorChannelProducts || {}
  for (const name of Object.keys(rivals)) {
    const map = rivals[name] || {}
    for (const code of platforms.value) {
      if (map[code]) rows.push({ name, platform: code, productId: map[code] })
    }
  }
  return rows
})
const hitEmpty = computed(() => {
  if (!project.value) return '还没有查找结果。先选择项目。'
  return searched.value ? '没有符合条件的商品。试试换个关键词。' : '还没有查找结果。选平台、填关键词后点查找。'
})

function projectOption(row: { name?: string; brand?: string; mainModel?: string }) {
  const extra = [row.brand, row.mainModel].filter(Boolean).join(' ')
  return extra ? `${row.name} · ${extra}` : row.name || '未命名项目'
}

function selectedProjectId() {
  const fromQuery = Number(route.query.project)
  if (Number.isFinite(fromQuery) && fromQuery > 0) return fromQuery
  const fromParam = Number(route.params.id)
  if (Number.isFinite(fromParam) && fromParam > 0) return fromParam
  return null
}

function filledLabel(row: { platform?: string; productId?: string }) {
  const code = row.platform || platform.value
  const pid = row.productId || ''
  const own = project.value?.channelProducts || {}
  if (own[code] === pid || displayProductId(code, own[code]) === displayProductId(code, pid)) return '已填入本品'
  const rivals = project.value?.competitorChannelProducts || {}
  for (const name of Object.keys(rivals)) {
    const filled = (rivals[name] || {})[code]
    if (filled === pid || displayProductId(code, filled) === displayProductId(code, pid)) return '已填入 ' + name
  }
  return '未填入'
}

async function loadProjects() {
  const { data } = await http.get('/projects', { params: { page: 1, size: 100 } })
  projects.value = data.data?.records || []
}

async function load() {
  if (!projectId.value) {
    project.value = null
    return
  }
  const { data } = await http.get(`/projects/${projectId.value}`)
  project.value = data.data
  keyword.value = project.value?.mainModel || project.value?.name || ''
  const first = platforms.value[0]
  if (first && !platforms.value.includes(platform.value)) platform.value = first
}

async function onProjectChange() {
  hits.value = []
  parsedRows.value = []
  searched.value = false
  hasMore.value = false
  searchHint.value = ''
  if (projectId.value) {
    router.replace({ path: '/app/products', query: { project: String(projectId.value) } })
  }
  await load()
}

async function search(nextPage: number) {
  if (!projectId.value) {
    ElMessage.warning('请先选择项目')
    return
  }
  if (!keyword.value.trim()) {
    ElMessage.warning('请填写关键词')
    return
  }
  searching.value = true
  try {
    const { data } = await http.get(`/projects/${projectId.value}/product-ids/search`, {
      params: {
        platform: platform.value,
        keyword: keyword.value.trim(),
        page: nextPage,
        searchId: nextPage > 1 ? nextSearchId.value : undefined,
      },
      timeout: 130000,
    })
    const result = data.data || {}
    hits.value = (result.items || []).map((row: any) => ({ ...row, platform: result.platform || platform.value }))
    page.value = result.page || nextPage
    hasMore.value = Boolean(result.hasMore)
    nextSearchId.value = result.nextSearchId || ''
    searchHint.value = result.hint || ''
    searched.value = true
  } finally {
    searching.value = false
  }
}

async function parseUrl() {
  if (!projectId.value) {
    ElMessage.warning('请先选择项目')
    return
  }
  if (!detailUrl.value.trim()) {
    ElMessage.warning('请贴商品详情链接')
    return
  }
  parsing.value = true
  try {
    const { data } = await http.post(`/projects/${projectId.value}/product-ids/parse`, { url: detailUrl.value.trim() })
    parsedRows.value = [data.data]
    ElMessage.success('已取出编号')
  } finally {
    parsing.value = false
  }
}

async function fillMain(row: any) {
  filling.value = true
  try {
    const { data } = await http.post(`/projects/${projectId.value}/product-ids/fill`, {
      target: 'main',
      platform: row.platform || platform.value,
      productId: row.productId,
    })
    project.value = data.data
    ElMessage.success('已填入本品')
  } finally {
    filling.value = false
  }
}

function openRival(row: any) {
  pending.value = { ...row, platform: row.platform || platform.value }
  rivalName.value = competitorNames.value[0] || ''
  rivalVisible.value = true
}

async function fillRival() {
  if (!rivalName.value.trim()) {
    ElMessage.warning('请填写竞品名称')
    return
  }
  if (!pending.value) return
  filling.value = true
  try {
    const { data } = await http.post(`/projects/${projectId.value}/product-ids/fill`, {
      target: 'competitor',
      competitorName: rivalName.value.trim(),
      platform: pending.value.platform,
      productId: pending.value.productId,
    })
    project.value = data.data
    rivalVisible.value = false
    ElMessage.success('已填入竞品')
  } finally {
    filling.value = false
  }
}

watch(
  () => route.query.project,
  async () => {
    const next = selectedProjectId()
    if (next === projectId.value) return
    projectId.value = next
    await load()
  },
)

onMounted(async () => {
  await loadProjects()
  projectId.value = selectedProjectId() || projects.value[0]?.id || null
  await load()
})
</script>
