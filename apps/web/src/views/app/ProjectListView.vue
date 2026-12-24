<template>
  <div>
    <div class="page-head">
      <div>
        <h2>项目</h2>
        <p class="muted">按品牌、型号看评论洞察。可同步京东、淘宝、抖音、小红书和亚马逊。</p>
      </div>
      <div class="page-actions">
        <el-button text @click="load">刷新</el-button>
        <el-button text @click="router.push('/app/guide')">怎么用</el-button>
        <el-button text @click="guideVisible = true">怎么走一遍</el-button>
        <el-button v-permission="'project:edit'" type="primary" @click="openEdit()">新建项目</el-button>
      </div>
    </div>
    <div class="panel">
    <div class="toolbar">
      <el-input
        v-model="keyword"
        clearable
        placeholder="搜索项目、品牌或型号"
        style="width: 240px"
        @keyup.enter="search"
      />
      <el-button @click="search">查询</el-button>
      <el-button text @click="reset">重置</el-button>
    </div>
    <el-table :data="table.records" v-loading="loading" :empty-text="emptyText">
      <el-table-column label="项目" min-width="180">
        <template #default="{ row }">
          <a class="name-link" @click.prevent="router.push(`/app/projects/${row.id}`)">{{ row.name }}</a>
          <p class="cell-note">评论 {{ row.reviewCount || 0 }} 条</p>
        </template>
      </el-table-column>
      <el-table-column label="品牌" min-width="100">
        <template #default="{ row }">{{ row.brand || '—' }}</template>
      </el-table-column>
      <el-table-column label="主型号" min-width="100">
        <template #default="{ row }">{{ row.mainModel || '—' }}</template>
      </el-table-column>
      <el-table-column label="品类" min-width="100">
        <template #default="{ row }">{{ row.category || '—' }}</template>
      </el-table-column>
      <el-table-column label="交付档" min-width="140">
        <template #default="{ row }">{{ deliveryLabel(row.delivery) }}</template>
      </el-table-column>
      <el-table-column label="平台" min-width="200">
        <template #default="{ row }">{{ platformListLabel(row.platforms) }}</template>
      </el-table-column>
      <el-table-column label="时间" width="168">
        <template #default="{ row }">{{ formatClock(row.createdAt) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="140">
        <template #default="{ row }">
          <div class="row-actions">
            <el-button v-permission="'project:edit'" text @click="openEdit(row)">编辑</el-button>
            <el-button v-permission="'project:delete'" text type="danger" @click="onDelete(row)">删除</el-button>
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

    <el-dialog v-model="visible" :title="form.id ? '编辑项目' : '新建项目'" width="560px">
      <el-form label-width="100px">
        <el-form-item label="名称"><el-input v-model="form.name" /></el-form-item>
        <el-form-item label="品类">
          <el-select v-model="form.aspectPackId" placeholder="选方面词典品类" style="width: 100%">
            <el-option v-for="pack in allowedPacks" :key="pack.id" :label="pack.name" :value="pack.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="交付档">
          <el-checkbox v-model="form.delivery.lighting" disabled>灯具包</el-checkbox>
          <el-checkbox v-model="form.delivery.appliance">家电包</el-checkbox>
          <el-checkbox v-model="form.delivery.personalCare">个护包</el-checkbox>
          <el-checkbox v-model="form.delivery.overseas" @change="onOverseasChange">海外档</el-checkbox>
        </el-form-item>
        <el-form-item label="品牌"><el-input v-model="form.brand" /></el-form-item>
        <el-form-item label="主型号"><el-input v-model="form.mainModel" placeholder="例如演示吸顶灯" /></el-form-item>
        <el-form-item label="竞品"><el-input v-model="competitorsText" placeholder="例如星辉竞品灯" /></el-form-item>
        <el-form-item label="关键词"><el-input v-model="keywordsText" placeholder="逗号分隔" /></el-form-item>
        <el-form-item label="平台">
          <el-checkbox-group v-model="form.platforms" @change="onPlatformsChange">
            <el-checkbox label="xiaohongshu">小红书</el-checkbox>
            <el-checkbox label="jd">京东</el-checkbox>
            <el-checkbox label="taobao">淘宝</el-checkbox>
            <el-checkbox label="douyin">抖音</el-checkbox>
            <el-checkbox label="amazon">亚马逊</el-checkbox>
          </el-checkbox-group>
        </el-form-item>
        <el-form-item label="京东商品ID"><el-input v-model="form.channelProducts.jd" placeholder="数据服务用，可空" /></el-form-item>
        <el-form-item label="淘宝商品ID"><el-input v-model="form.channelProducts.taobao" placeholder="数据服务用，可空" /></el-form-item>
        <el-form-item label="抖音商品ID"><el-input v-model="form.channelProducts.douyin" placeholder="数据服务用，可空" /></el-form-item>
        <el-form-item label="小红书商品ID"><el-input v-model="form.channelProducts.xiaohongshu" placeholder="数据服务用，可空" /></el-form-item>
        <el-form-item v-if="overseasOn" label="亚马逊商品ID"><el-input v-model="form.channelProducts.amazon" placeholder="数据服务用，可空" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="visible = false">取消</el-button>
        <el-button type="primary" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="guideVisible" title="怎么走一遍" width="560px">
      <ol class="guide-steps">
        <li>新建项目。默认灯具包；需要时勾选家电包、个护包或海外档。用样例时主型号填「演示吸顶灯」，竞品填「星辉竞品灯」。</li>
        <li>进入项目，点「同步各平台」，等评价写入后再清洗并分析。没配齐时仍是样例。</li>
        <li>点「清洗并分析」。可以离开页面，稍后再回来看结果。</li>
        <li>页头选「洞察月份」，看本月判断、舆情、爆品拆解和口碑预警；再点「生成本月洞察」。</li>
        <li>点「打开洞察」，或侧栏「报告」按月份打开。点「查看原评」核对原文；需要带走时导出 PDF、PPT、表格或文稿。</li>
      </ol>
      <p class="muted">分析服务未启动、或还没配模型 Key 时，会提示失败或按词典降级，不要当成系统坏了。</p>
      <template #footer>
        <el-button @click="guideVisible = false">关闭</el-button>
        <el-button v-permission="'project:edit'" type="primary" @click="guideThenCreate">去新建项目</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import http from '@/api/http'
import { deliveryLabel, formatClock, platformListLabel } from '@/utils/labels'

const router = useRouter()
const loading = ref(false)
const page = ref(1)
const keyword = ref('')
const table = reactive({ records: [] as any[], total: 0 })
const visible = ref(false)
const guideVisible = ref(false)
const filtered = computed(() => Boolean(keyword.value.trim()))
const emptyText = computed(() =>
  filtered.value
    ? '没有符合条件的项目。试试重置筛选。'
    : '还没有项目。点右上角新建。',
)
const competitorsText = ref('')
const keywordsText = ref('')
const packs = ref<any[]>([])
const emptyChannelProducts = () => ({
  jd: '',
  taobao: '',
  douyin: '',
  xiaohongshu: '',
  amazon: '',
})
const emptyDelivery = () => ({
  lighting: true,
  appliance: false,
  personalCare: false,
  overseas: false,
})
const form = reactive<any>({
  id: null,
  name: '',
  aspectPackId: null as number | null,
  delivery: emptyDelivery(),
  brand: '',
  mainModel: '',
  platforms: [] as string[],
  channelProducts: emptyChannelProducts(),
})
const allowedPacks = computed(() => {
  const codes = new Set<string>(['lighting'])
  if (form.delivery.appliance) codes.add('appliance')
  if (form.delivery.personalCare) codes.add('personal_care')
  return packs.value.filter((row) => codes.has(row.code))
})
const overseasOn = computed(() =>
  !!form.delivery.overseas
  || (form.platforms || []).includes('amazon'),
)

function onPlatformsChange() {
  if ((form.platforms || []).includes('amazon')) {
    form.delivery.overseas = true
  }
}

function onOverseasChange() {
  if (!form.delivery.overseas) {
    form.platforms = (form.platforms || []).filter((code: string) => code !== 'amazon')
  }
}

function defaultPackId() {
  const lighting = packs.value.find((row) => row.code === 'lighting')
  return lighting?.id || packs.value[0]?.id || null
}

function deliveryFromRow(row: any) {
  const list = row?.delivery?.packs || ['lighting']
  return {
    lighting: true,
    appliance: list.includes('appliance'),
    personalCare: list.includes('personal_care'),
    overseas: !!row?.delivery?.overseas,
  }
}

function deliveryPayload() {
  const list = ['lighting']
  if (form.delivery.appliance) list.push('appliance')
  if (form.delivery.personalCare) list.push('personal_care')
  return { packs: list, overseas: overseasOn.value }
}

async function loadPacks() {
  const { data } = await http.get('/dicts/packs')
  packs.value = data.data || []
}

async function load() {
  loading.value = true
  try {
    const { data } = await http.get('/projects', {
      params: {
        page: page.value,
        size: 10,
        keyword: keyword.value.trim() || undefined,
      },
    })
    table.records = data.data.records
    table.total = Number(data.data.total)
  } finally {
    loading.value = false
  }
}

function search() {
  page.value = 1
  load()
}

function reset() {
  keyword.value = ''
  page.value = 1
  load()
}

function guideThenCreate() {
  guideVisible.value = false
  openEdit()
}

function openEdit(row?: any) {
  if (row) {
    Object.assign(form, row)
    form.delivery = deliveryFromRow(row)
    form.aspectPackId = row.aspectPackId || defaultPackId()
    if (!allowedPacks.value.some((pack) => pack.id === form.aspectPackId)) {
      form.aspectPackId = allowedPacks.value[0]?.id || form.aspectPackId
    }
    const products = row.channelProducts || {}
    form.channelProducts = {
      jd: products.jd || '',
      taobao: products.taobao || '',
      douyin: products.douyin || '',
      xiaohongshu: products.xiaohongshu || '',
      amazon: products.amazon || '',
    }
    form.platforms = (form.platforms || []).filter((code: string) => code !== 'shopee')
    if ((form.platforms || []).includes('amazon')) {
      form.delivery.overseas = true
    } else if (!form.delivery.overseas) {
      form.platforms = (form.platforms || []).filter((code: string) => code !== 'amazon')
    }
    competitorsText.value = (row.competitors || []).join(',')
    keywordsText.value = (row.keywords || []).join(',')
  } else {
    Object.assign(form, {
      id: null,
      name: '',
      aspectPackId: defaultPackId(),
      delivery: emptyDelivery(),
      brand: '',
      mainModel: '',
      platforms: [],
      channelProducts: emptyChannelProducts(),
    })
    competitorsText.value = ''
    keywordsText.value = ''
  }
  visible.value = true
}

function split(v: string) {
  return v.split(/[,，]/).map((s) => s.trim()).filter(Boolean)
}

async function save() {
  const payload = {
    name: form.name,
    aspectPackId: form.aspectPackId,
    delivery: deliveryPayload(),
    brand: form.brand,
    mainModel: form.mainModel,
    competitors: split(competitorsText.value),
    keywords: split(keywordsText.value),
    platforms: form.platforms,
    channelProducts: {
      jd: form.channelProducts?.jd || '',
      taobao: form.channelProducts?.taobao || '',
      douyin: form.channelProducts?.douyin || '',
      xiaohongshu: form.channelProducts?.xiaohongshu || '',
      amazon: overseasOn.value ? (form.channelProducts?.amazon || '') : '',
    },
    competitorChannelProducts: form.id ? (form.competitorChannelProducts || {}) : {},
  }
  if (form.id) await http.put(`/projects/${form.id}`, payload)
  else {
    await http.post('/projects', payload)
    page.value = 1
  }
  ElMessage.success('已保存')
  visible.value = false
  await load()
}

async function onDelete(row: any) {
  await ElMessageBox.confirm(`删除项目「${row.name}」后，评论、报告和检索数据会一并清除，且无法恢复。`, '删除项目', { type: 'warning' })
  await http.delete(`/projects/${row.id}`)
  ElMessage.success('已删除')
  await load()
}

onMounted(async () => {
  await loadPacks()
  await load()
})
</script>
