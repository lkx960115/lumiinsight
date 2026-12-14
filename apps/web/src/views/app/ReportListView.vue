<template>
  <div>
    <div class="page-head">
      <div>
        <h2>报告</h2>
        <p class="muted">按品牌按月交付洞察。灯具是第一套品类包，家电、个护可加售，海外单独一档。每条结论都能点回原评。</p>
      </div>
      <div class="page-actions">
        <el-button text @click="load">刷新</el-button>
      </div>
    </div>
    <div class="panel">
      <div class="toolbar">
        <el-select v-model="month" clearable placeholder="全部月份" style="width: 140px" @change="search">
          <el-option v-for="item in months" :key="item" :label="formatMonth(item)" :value="item" />
        </el-select>
        <el-input
          v-model="keyword"
          clearable
          placeholder="搜索品牌、型号或报告名"
          style="width: 240px"
          @keyup.enter="search"
        />
        <el-button @click="search">查询</el-button>
        <el-button text @click="reset">重置</el-button>
      </div>
      <el-table :data="table.records" v-loading="loading" :empty-text="emptyText">
        <el-table-column label="报告" min-width="220">
          <template #default="{ row }">
            <a class="name-link" @click.prevent="router.push(`/app/reports/${row.id}`)">{{ row.title }}</a>
            <p class="cell-note">{{ row.projectName }}</p>
          </template>
        </el-table-column>
        <el-table-column label="品牌" min-width="100">
          <template #default="{ row }">{{ row.brand || '—' }}</template>
        </el-table-column>
        <el-table-column label="主型号" min-width="100">
          <template #default="{ row }">{{ row.mainModel || '—' }}</template>
        </el-table-column>
        <el-table-column label="交付档" min-width="140">
          <template #default="{ row }">{{ row.deliveryLabel || '灯具包' }}</template>
        </el-table-column>
        <el-table-column label="月份" min-width="110">
          <template #default="{ row }">{{ row.periodLabel || formatMonth(row.periodYm) }}</template>
        </el-table-column>
        <el-table-column label="状态" min-width="180">
          <template #default="{ row }">
            <span class="status-text" :class="{ 'is-ok': row.status === 'READY', 'is-bad': row.status === 'FAILED' }">
              {{ jobStatusLabel(row.status) }}
            </span>
            <p v-if="row.message" class="cell-note">{{ row.message }}</p>
          </template>
        </el-table-column>
        <el-table-column label="时间" width="168">
          <template #default="{ row }">{{ formatClock(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="88">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button text @click="router.push(`/app/reports/${row.id}`)">打开</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination
        class="pager"
        background
        hide-on-single-page
        layout="total, prev, pager, next"
        :page-size="10"
        :total="table.total"
        v-model:current-page="page"
        @current-change="load"
      />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import http from '@/api/http'
import { formatClock, formatMonth, jobStatusLabel } from '@/utils/labels'

const router = useRouter()
const loading = ref(false)
const page = ref(1)
const month = ref('')
const keyword = ref('')
const months = ref<string[]>([])
const table = reactive({ records: [] as any[], total: 0 })
const filtered = computed(() => Boolean(month.value || keyword.value.trim()))
const emptyText = computed(() =>
  filtered.value
    ? '没有符合条件的月度洞察。试试重置筛选。'
    : '还没有月度洞察。请到项目里清洗并分析后，点「生成本月洞察」。',
)

async function loadMonths() {
  try {
    const { data } = await http.get('/reports/months')
    months.value = data.data || []
  } catch {
    months.value = []
  }
}

async function load() {
  loading.value = true
  try {
    const { data } = await http.get('/reports', {
      params: {
        page: page.value,
        size: 10,
        month: month.value || undefined,
        keyword: keyword.value.trim() || undefined,
      },
    })
    table.records = data.data.records || []
    table.total = Number(data.data.total) || 0
  } finally {
    loading.value = false
  }
}

function search() {
  page.value = 1
  load()
}

function reset() {
  month.value = ''
  keyword.value = ''
  page.value = 1
  load()
}

onMounted(async () => {
  await loadMonths()
  await load()
})
</script>
