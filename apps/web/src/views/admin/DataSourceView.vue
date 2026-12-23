<template>
  <div>
    <div class="page-head">
      <div>
        <h2>数据服务</h2>
        <p class="muted">
          第三方按次计费取数。一次调用里通常有多条评价。Just One 按接口计价，成功一次按该接口实扣，失败不记花费。评价原文从服务商拉，Token 加密保存，页面只显示后四位。项目里点同步才会拉；花费达到日预算当天就停。
        </p>
      </div>
      <div class="page-actions">
        <el-button text @click="load">刷新</el-button>
        <el-button v-permission="'admin:datasource:edit'" type="primary" @click="openProvider()">新增数据服务</el-button>
      </div>
    </div>

    <div class="product-section" style="margin-top: 0">
      <h3>联调准备</h3>
      <div class="panel" style="padding: 16px 20px">
        <p class="muted">真拉前按这个顺序核一遍。测连通在供应商成功返回时按该接口单价计费；通过后再到项目里填商品ID并同步。</p>
        <div class="overview-stats">
          <div v-for="item in readiness" :key="item.label" class="overview-stat">
            <strong class="status-text" :class="item.ok ? 'is-ok' : 'is-bad'">{{ item.ok ? '已齐' : '待做' }}</strong>
            <span>{{ item.label }}</span>
          </div>
        </div>
        <p v-if="readinessReady" class="muted">准备齐了：到项目详情填各平台商品ID，再点「同步各平台」真拉。</p>
        <p v-else class="muted">{{ readinessHint }}</p>
      </div>
    </div>

    <div class="panel">
      <el-table :data="providers" empty-text="还没有数据服务。点右上角新增，填服务商地址和 Token。">
        <el-table-column label="名称" min-width="180">
          <template #default="{ row }">
            <div>{{ row.name }}</div>
            <p class="cell-note">{{ row.remark || '按次计费' }}</p>
          </template>
        </el-table-column>
        <el-table-column label="接口地址" min-width="220">
          <template #default="{ row }">
            <div class="muted">{{ row.baseUrl }}</div>
            <p class="cell-note">{{ channelSummary(row) }}</p>
          </template>
        </el-table-column>
        <el-table-column label="单价与预算" min-width="220">
          <template #default="{ row }">
            <div>{{ row.justOnePricing ? '按接口计价' : money(row.pricePerItem) + ' / 次' }}</div>
            <p class="cell-note">{{ priceNote(row) }}</p>
            <p class="cell-note">日预算 {{ row.dailyBudgetYuan > 0 ? money(row.dailyBudgetYuan) + ' 元' : '不限' }}</p>
          </template>
        </el-table-column>
        <el-table-column label="今日用量" min-width="200">
          <template #default="{ row }">
            <div>{{ row.todayItemCount }} 条 · {{ money(row.todayCostYuan) }} 元</div>
            <p class="cell-note">{{ remainText(row) }}</p>
          </template>
        </el-table-column>
        <el-table-column label="状态" min-width="170">
          <template #default="{ row }">
            <div class="ds-status">
              <el-switch
                :model-value="row.enabled"
                :active-value="1"
                :inactive-value="0"
                :disabled="!canEdit"
                @change="(val: number) => toggleProvider(row, val)"
              />
              <span class="status-text" :class="row.hasKey ? 'is-ok' : 'is-bad'">
                {{ row.hasKey ? row.apiKeyMasked : '未填 Token' }}
              </span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="220">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button v-permission="'admin:datasource:edit'" text @click="openProvider(row)">编辑</el-button>
              <el-button v-permission="'admin:datasource:edit'" text @click="openChannel(row)">配平台</el-button>
              <el-button
                v-permission="'admin:datasource:edit'"
                text
                :disabled="!canTest(row)"
                @click="openTest(row)"
              >
                测连通
              </el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <div class="product-section">
      <h3>最近调用</h3>
      <div class="panel">
        <el-table :data="usageRows" empty-text="还没有调用记录。测连通或项目同步后会出现在这里。">
          <el-table-column label="服务" min-width="140">
            <template #default="{ row }">{{ row.providerName }}</template>
          </el-table-column>
          <el-table-column label="平台" min-width="100">
            <template #default="{ row }">{{ platformLabel(row.platform) }}</template>
          </el-table-column>
          <el-table-column label="条数与花费" min-width="140">
            <template #default="{ row }">
              <div>{{ row.itemCount || 0 }} 条 · {{ money(row.costYuan) }} 元</div>
              <p class="cell-note">请求 {{ row.requestCount || 0 }} 次</p>
            </template>
          </el-table-column>
          <el-table-column label="状态" min-width="220">
            <template #default="{ row }">
              <span class="status-text" :class="row.success === 1 ? 'is-ok' : 'is-bad'">
                {{ row.success === 1 ? '成功' : '失败' }}
              </span>
              <p v-if="row.detail" class="cell-note">{{ row.detail }}</p>
            </template>
          </el-table-column>
          <el-table-column label="时间" width="168">
            <template #default="{ row }">{{ formatClock(row.createdAt) }}</template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <div class="product-section">
      <h3>先怎么填</h3>
      <div class="panel" style="padding: 16px 20px">
        <p class="muted">
          以 Just One API 为例：接口地址填 <span class="ds-mono">https://api.justoneapi.com</span>。
          配平台时可点「填入 Just One 模板」写入官方教程路径（京东
          <span class="ds-mono">/api/jd/get-item-comments/v1</span>、淘宝
          <span class="ds-mono">/api/taobao/get-item-comment/v3</span>、抖音
          <span class="ds-mono">/api/douyin-ec/get-item-comments/v1</span>、小红书
          <span class="ds-mono">/api/xiaohongshu/get-note-comment/v2</span>、亚马逊
          <span class="ds-mono">/api/amazon/get-product-top-reviews/v1</span>）。
          填完点「测连通」真拉第 1 页；列表路径或字段不对时，可按样例一键改映射。供应商成功返回就按该接口单价计费，失败不记花费。
        </p>
        <p class="muted">
          评价ID 必须稳定，否则同一批评论每天重复拉、重复扣钱。列表路径和字段映射都在「配平台」里改，换服务商只改配置，不用改代码。
        </p>
      </div>
    </div>

    <el-dialog v-model="pVisible" :title="pForm.id ? '编辑数据服务' : '新增数据服务'" width="600px">
      <el-form label-width="128px">
        <el-form-item label="名称">
          <el-input v-model="pForm.name" placeholder="如：Just One API" />
        </el-form-item>
        <el-form-item label="接口地址">
          <el-input v-model="pForm.baseUrl" placeholder="https://api.justoneapi.com" />
          <div class="muted">只填到域名，具体路径在「配平台」里填</div>
        </el-form-item>
        <el-form-item label="Token">
          <el-input
            v-model="pForm.apiKey"
            type="password"
            show-password
            :placeholder="pForm.id ? '留空则不改已保存的 Token' : '不会在页面回显明文'"
          />
        </el-form-item>
        <el-form-item :label="isJustOneForm ? '其余接口单价' : '单价'">
          <el-input v-model="pForm.pricePerItem" placeholder="0.2" style="width: 160px" />
          <span class="muted" style="margin-left: 8px">{{
            isJustOneForm
              ? '元/次。已对上的接口按 Just One 实扣，其余成功调用先按这个价'
              : '元/次。按供应商每次调用的扣费填，不是每条评论'
          }}</span>
        </el-form-item>
        <el-form-item label="日预算">
          <el-input v-model="pForm.dailyBudgetYuan" placeholder="50" style="width: 160px" />
          <span class="muted" style="margin-left: 8px">元，填 0 表示不限</span>
        </el-form-item>
        <el-form-item label="每天条数上限">
          <el-input v-model="pForm.dailyItemLimit" placeholder="5000" style="width: 160px" />
          <span class="muted" style="margin-left: 8px">填 0 表示不限</span>
        </el-form-item>
        <el-form-item label="单次最多翻页">
          <el-input v-model="pForm.maxPagesPerRun" placeholder="20" style="width: 160px" />
          <span class="muted" style="margin-left: 8px">控制一次同步最多花多少</span>
        </el-form-item>
        <el-form-item label="超时">
          <el-input v-model="pForm.timeoutMs" placeholder="120000" style="width: 160px" />
          <span class="muted" style="margin-left: 8px">毫秒，服务商建议 120000</span>
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="pForm.enabled" :active-value="1" :inactive-value="0" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="pForm.remark" placeholder="如：各平台评价，按次计费" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="pVisible = false">取消</el-button>
        <el-button type="primary" @click="saveProvider">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="cVisible" title="配置平台接口" width="640px">
      <div v-if="currentProvider?.channels?.length" class="ds-existing">
        <span class="muted">已配通道（点一条可直接改）：</span>
        <el-tag
          v-for="c in visibleChannels"
          :key="c.id"
          class="ds-tag"
          effect="plain"
          :type="c.platform === cForm.platform ? 'success' : 'info'"
          @click="editChannel(c)"
        >
          {{ platformLabel(c.platform) }} · {{ c.endpointPath }}
        </el-tag>
      </div>
      <el-form label-width="108px">
        <el-form-item label="平台">
          <el-select v-model="cForm.platform" style="width: 100%" placeholder="选择平台">
            <el-option v-for="item in PLATFORMS" :key="item.code" :label="item.name" :value="item.code" />
          </el-select>
        </el-form-item>
        <el-form-item label="接口路径">
          <div style="display: flex; gap: 8px; width: 100%; align-items: center">
            <el-input v-model="cForm.endpointPath" placeholder="/api/jd/get-item-comments/v1" />
            <el-button text @click="applyJustOnePreset">填入 Just One 模板</el-button>
          </div>
        </el-form-item>
        <el-form-item label="参数模板">
          <el-input v-model="cForm.requestTemplate" placeholder="itemId=${productId}&page=${page}" />
          <div class="muted">可用占位：${productId}、${page}、${pageSize}、${cursor}；Token 由系统自动附加</div>
        </el-form-item>
        <el-form-item label="列表路径">
          <el-input v-model="cForm.itemsPath" placeholder="$.data" />
          <div class="muted">返回里哪一节是评价数组，如 $.data 或 $.data.list</div>
        </el-form-item>
        <el-form-item label="下一页游标">
          <el-input v-model="cForm.nextCursorPath" placeholder="$.data.cursor" />
          <div class="muted">小红书这类按游标翻页时填；参数模板里写 ${cursor}</div>
        </el-form-item>
        <el-form-item label="还有下一页">
          <el-input v-model="cForm.hasMorePath" placeholder="$.data.has_more" />
          <div class="muted">返回里表示是否还有下一页的路径，可空</div>
        </el-form-item>
        <el-form-item label="字段映射">
          <el-input v-model="cForm.reviewMapping" type="textarea" :rows="7" placeholder='{"reviewId":"$.id","content":"$.content"}' />
          <div class="muted">左边是系统字段，右边是返回里的路径。reviewId 和 content 必须命中</div>
        </el-form-item>
        <el-form-item label="每页条数">
          <el-input v-model="cForm.pageSize" placeholder="20" style="width: 140px" />
          <span class="muted" style="margin-left: 8px">服务商固定条数时填 0</span>
        </el-form-item>
        <el-form-item label="支持竞品">
          <el-switch v-model="cForm.supportsCompetitor" :active-value="1" :inactive-value="0" />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="cForm.enabled" :active-value="1" :inactive-value="0" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cVisible = false">取消</el-button>
        <el-button type="primary" @click="saveChannel">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="tVisible" title="测连通" width="600px">
      <p class="muted">会用第 1 页真拉一次。供应商成功返回就按该接口单价计费，失败不记花费。只用来确认 Token 和字段对不对。</p>
      <el-form label-width="88px">
        <el-form-item label="平台">
          <el-select v-model="tForm.platform" style="width: 100%" placeholder="选择平台">
            <el-option v-for="item in testablePlatforms" :key="item.code" :label="item.name" :value="item.code" />
          </el-select>
        </el-form-item>
        <el-form-item label="商品ID">
          <el-input v-model="tForm.productId" placeholder="填一个真实商品ID，如 100012043978" />
        </el-form-item>
      </el-form>

      <div v-if="testResult" class="ds-test-result">
        <div class="ds-test-head">
          <span class="status-text" :class="testResult.ok ? 'is-ok' : 'is-bad'">
            {{ testResult.ok ? '通了' : '没通' }}
          </span>
          <span class="muted">{{ testResult.message }}</span>
        </div>
        <p class="cell-note">
          第 1 页 {{ testResult.itemCount }} 条，本次约 {{ money(testResult.costYuan) }} 元
          <span v-if="testResult.code !== null"> · 服务商 code={{ testResult.code }}</span>
        </p>
        <el-table :data="testResult.fields" size="small" empty-text="没有可显示的字段">
          <el-table-column label="字段" width="120" prop="name" />
          <el-table-column label="结果" width="90">
            <template #default="{ row }">
              <span class="status-text" :class="row.ok ? 'is-ok' : 'is-bad'">{{ row.ok ? '取到' : '没取到' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="样例" min-width="220">
            <template #default="{ row }">
              <span class="muted">{{ row.sample || '—' }}</span>
            </template>
          </el-table-column>
        </el-table>
        <p v-if="testResult.itemsPath" class="cell-note">列表路径：{{ testResult.itemsPath }}</p>
        <div v-if="testResult.itemKeys?.length" class="mt">
          <p class="muted">第一条评价里看到的字段（对照改映射）：</p>
          <el-table :data="testResult.itemKeys" size="small" empty-text="没有扁平字段">
            <el-table-column label="路径" width="160" prop="path" />
            <el-table-column label="样例" min-width="220" prop="sample" />
          </el-table>
        </div>
        <p v-if="!testResult.ok" class="muted">先看没取到的字段，多半是列表路径或字段映射填错了。可点「按样例改映射」写回通道。</p>
      </div>

      <template #footer>
        <el-button @click="tVisible = false">关闭</el-button>
        <el-button
          v-permission="'admin:datasource:edit'"
          :disabled="!canApplySuggestion"
          :loading="applyingSuggestion"
          @click="applyTestSuggestion"
        >
          按样例改映射
        </el-button>
        <el-button type="primary" :loading="testing" @click="doTest">拉一次试试</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useAuthStore } from '@/stores/auth'
import http from '@/api/http'
import { ElMessage } from 'element-plus'
import { formatClock, platformLabel } from '@/utils/labels'

const PLATFORMS = [
  { code: 'jd', name: '京东' },
  { code: 'taobao', name: '淘宝/天猫' },
  { code: 'douyin', name: '抖音' },
  { code: 'xiaohongshu', name: '小红书' },
  { code: 'amazon', name: '亚马逊' },
]

const JUSTONE_PRESETS: Record<
  string,
  {
    endpointPath: string
    requestTemplate: string
    itemsPath: string
    nextCursorPath?: string
    hasMorePath?: string
    mapping: Record<string, string>
    pageSize: number
  }
> = {
  jd: {
    endpointPath: '/api/jd/get-item-comments/v1',
    requestTemplate: 'itemId=${productId}&page=${page}',
    itemsPath: '$.data.data',
    mapping: {
      reviewId: '$.commentId',
      content: '$.content',
      reviewTime: '$.creationTime',
      likeCount: '$.usefulVoteCount',
      productId: '$.productId',
      sourceUrl: '$.url',
    },
    pageSize: 10,
  },
  taobao: {
    endpointPath: '/api/taobao/get-item-comment/v3',
    requestTemplate: 'itemId=${productId}&orderType=feedbackdate&page=${page}',
    itemsPath: '$.data.comments',
    hasMorePath: '$.data.hasNextPage',
    mapping: {
      reviewId: '$.id',
      content: '$.content',
      reviewTime: '$.feedbackDate',
      likeCount: '$.useful',
      productId: '$.auctionNumId',
      sourceUrl: '$.url',
    },
    pageSize: 20,
  },
  douyin: {
    endpointPath: '/api/douyin-ec/get-item-comments/v1',
    requestTemplate: 'itemId=${productId}&page=${page}',
    itemsPath: '$.data.Comments',
    hasMorePath: '$.data.HasMore',
    mapping: {
      reviewId: '$.Id',
      content: '$.Content',
      reviewTime: '$.CommentTime',
      likeCount: '$.Likes',
      productId: '$.ProductId',
      sourceUrl: '$.url',
    },
    pageSize: 20,
  },
  xiaohongshu: {
    endpointPath: '/api/xiaohongshu/get-note-comment/v2',
    requestTemplate: 'noteId=${productId}&sort=latest&lastCursor=${cursor}',
    itemsPath: '$.data.comments',
    nextCursorPath: '$.data.cursor',
    hasMorePath: '$.data.has_more',
    mapping: {
      reviewId: '$.id',
      content: '$.content',
      reviewTime: '$.create_time',
      likeCount: '$.like_count',
      productId: '$.note_id',
      sourceUrl: '$.url',
    },
    pageSize: 20,
  },
  amazon: {
    endpointPath: '/api/amazon/get-product-top-reviews/v1',
    requestTemplate: 'asin=${productId}&country=US',
    itemsPath: '$.data.reviews',
    mapping: {
      reviewId: '$.review_id',
      content: '$.review_comment',
      reviewTime: '$.review_date_iso',
      likeCount: '$.helpful_votes',
      productId: '$.reviewed_product_asin',
      sourceUrl: '$.review_link',
    },
    pageSize: 20,
  },
}

function emptyProvider() {
  return {
    id: null,
    name: 'Just One API',
    baseUrl: 'https://api.justoneapi.com',
    apiKey: '',
    protocol: 'HTTP_JSON',
    pricePerItem: 0.2,
    dailyBudgetYuan: 50,
    dailyItemLimit: 5000,
    maxPagesPerRun: 20,
    timeoutMs: 120000,
    maxRetry: 1,
    enabled: 1,
    remark: '各平台评价，按次计费',
  }
}

function emptyChannel(platform = 'jd') {
  const preset = JUSTONE_PRESETS[platform] || JUSTONE_PRESETS.jd
  return {
    platform,
    endpointPath: '',
    httpMethod: 'GET',
    requestTemplate: preset.requestTemplate,
    itemsPath: preset.itemsPath,
    nextCursorPath: preset.nextCursorPath || '',
    hasMorePath: preset.hasMorePath || '',
    reviewMapping: JSON.stringify(preset.mapping, null, 2),
    pageSize: preset.pageSize,
    supportsCompetitor: 1,
    enabled: 1,
  }
}

const auth = useAuthStore()
const canEdit = computed(() => auth.has('admin:datasource:edit'))

const providers = ref<any[]>([])
const usageRows = ref<any[]>([])

const readiness = computed(() => {
  const list = providers.value || []
  const hasProvider = list.length > 0
  const hasKey = list.some((row) => row.hasKey)
  const hasChannel = list.some((row) => (row.channels || []).some((item: any) => item.enabled === 1))
  const hasTestOk = (usageRows.value || []).some(
    (row) => row.success === 1 && String(row.detail || '').includes('通了'),
  )
  return [
    { label: '已新增数据服务', ok: hasProvider },
    { label: '已填 Token', ok: hasKey },
    { label: '已配并启用平台', ok: hasChannel },
    { label: '测连通曾通过', ok: hasTestOk },
  ]
})

const readinessReady = computed(() => readiness.value.every((item) => item.ok))

const readinessHint = computed(() => {
  const first = readiness.value.find((item) => !item.ok)
  if (!first) return ''
  if (first.label === '已新增数据服务') return '下一步：点右上角「新增数据服务」，填地址和 Token。'
  if (first.label === '已填 Token') return '下一步：点「编辑」填入 Token 并保存。'
  if (first.label === '已配并启用平台') return '下一步：点「配平台」，可先「填入 Just One 模板」再保存。'
  return '下一步：点「测连通」，填真实商品ID拉一次试试。'
})
const pVisible = ref(false)
const cVisible = ref(false)
const tVisible = ref(false)
const testing = ref(false)
const applyingSuggestion = ref(false)
const testResult = ref<any>(null)
const currentProvider = ref<any>(null)

const canApplySuggestion = computed(() => {
  if (!testResult.value || !currentProvider.value) return false
  return !!(testResult.value.itemsPath || (testResult.value.suggestedMapping && Object.keys(testResult.value.suggestedMapping).length))
})

const pForm = reactive<any>(emptyProvider())
const cForm = reactive<any>(emptyChannel())
const tForm = reactive<any>({ platform: 'jd', productId: '' })
const isJustOneForm = computed(() => String(pForm.baseUrl || '').toLowerCase().includes('justoneapi.com'))

const visibleChannels = computed(() =>
  (currentProvider.value?.channels || []).filter((item: any) => item.platform !== 'shopee'),
)

const testablePlatforms = computed(() => {
  const list = currentProvider.value?.channels || []
  const enabled = list.filter((item: any) => item.enabled === 1).map((item: any) => item.platform)
  return PLATFORMS.filter((item) => enabled.includes(item.code))
})

function applyJustOnePreset() {
  const preset = JUSTONE_PRESETS[cForm.platform]
  if (!preset) {
    ElMessage.warning('这个平台还没有 Just One 模板')
    return
  }
  cForm.endpointPath = preset.endpointPath
  cForm.requestTemplate = preset.requestTemplate
  cForm.itemsPath = preset.itemsPath
  cForm.nextCursorPath = preset.nextCursorPath || ''
  cForm.hasMorePath = preset.hasMorePath || ''
  cForm.reviewMapping = JSON.stringify(preset.mapping, null, 2)
  cForm.pageSize = preset.pageSize
  cForm.httpMethod = 'GET'
  ElMessage.success('已填入 ' + platformLabel(cForm.platform) + ' 的 Just One 模板，请再测连通核对字段')
}

async function load() {
  const [providersResp, usageResp] = await Promise.all([
    http.get('/admin/datasource/providers'),
    http.get('/admin/datasource/usage', { params: { limit: 50 } }),
  ])
  providers.value = providersResp.data.data
  usageRows.value = usageResp.data.data || []
}

function money(value?: number | string | null) {
  const num = Number(value || 0)
  return num.toFixed(num >= 1 ? 2 : 4).replace(/0+$/, '').replace(/\.$/, '')
}

function priceNote(row: any) {
  if (!row.justOnePricing) {
    return '按每次调用计价，不是按评论条数'
  }
  return `亚马逊查找和评论 0.10，京东查找 0.15，淘宝查找 0.20，抖音查找 0.25，小红书评论 0.15。其余成功调用先按 ${money(row.pricePerItem)} 元`
}

function remainText(row: any) {
  if (!row.dailyBudgetYuan || Number(row.dailyBudgetYuan) <= 0) {
    return `今天已用 ${row.todayItemCount} 条，额度不限`
  }
  if (row.remainingBudgetYuan === null || row.remainingBudgetYuan === undefined) {
    return `今天已用 ${row.todayItemCount} 条`
  }
  return `还剩 ${money(row.remainingBudgetYuan)} 元，超了今天不再拉`
}

function channelSummary(row: any) {
  const list = (row.channels || []).filter((item: any) => item.enabled === 1)
  if (!list.length) {
    return '还没配平台，点「配平台」填接口和字段'
  }
  return list.map((item: any) => platformLabel(item.platform)).join('、') + ' 已配'
}

function openProvider(row?: any) {
  Object.assign(pForm, row ? { ...row, apiKey: '' } : emptyProvider())
  pVisible.value = true
}

async function saveProvider() {
  const payload: any = {
    name: pForm.name,
    protocol: 'HTTP_JSON',
    baseUrl: pForm.baseUrl,
    pricePerItem: pForm.pricePerItem,
    dailyBudgetYuan: pForm.dailyBudgetYuan,
    dailyItemLimit: pForm.dailyItemLimit,
    maxPagesPerRun: pForm.maxPagesPerRun,
    timeoutMs: pForm.timeoutMs,
    maxRetry: pForm.maxRetry,
    enabled: pForm.enabled,
    remark: pForm.remark,
  }
  if (pForm.apiKey) {
    payload.apiKey = pForm.apiKey
  }
  if (pForm.id) {
    await http.put(`/admin/datasource/providers/${pForm.id}`, payload)
  } else {
    await http.post('/admin/datasource/providers', payload)
  }
  pVisible.value = false
  await load()
}

async function toggleProvider(row: any, val: number) {
  try {
    await http.put(`/admin/datasource/providers/${row.id}`, {
      name: row.name,
      protocol: row.protocol,
      baseUrl: row.baseUrl,
      pricePerItem: row.pricePerItem,
      dailyBudgetYuan: row.dailyBudgetYuan,
      dailyItemLimit: row.dailyItemLimit,
      maxPagesPerRun: row.maxPagesPerRun,
      timeoutMs: row.timeoutMs,
      maxRetry: row.maxRetry,
      enabled: val,
      remark: row.remark,
    })
    row.enabled = val
    await load()
  } catch {
    await load()
  }
}

function openChannel(row: any) {
  currentProvider.value = row
  const used = new Set((row.channels || []).map((c: any) => c.platform))
  const next = PLATFORMS.find((p) => !used.has(p.code))?.code || 'jd'
  Object.assign(cForm, emptyChannel(next), { id: null })
  cVisible.value = true
}

function editChannel(ch: any) {
  Object.assign(cForm, emptyChannel(), { ...ch, reviewMapping: pretty(ch.reviewMapping) })
}

function pretty(json: string) {
  try {
    return JSON.stringify(JSON.parse(json), null, 2)
  } catch {
    return json
  }
}

async function saveChannel() {
  try {
    await http.put(`/admin/datasource/providers/${currentProvider.value.id}/channels`, { ...cForm })
    cVisible.value = false
    ElMessage.success('已保存')
    await load()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.message || '保存失败，请检查必填项')
  }
}

function enabledChannelCount(row: any) {
  return (row?.channels || []).filter((item: any) => item.enabled === 1).length
}

function canTest(row: any) {
  return Boolean(row?.hasKey && enabledChannelCount(row) > 0)
}

function openTest(row: any) {
  if (!row?.hasKey) {
    ElMessage.warning('请先编辑填入 Token，再测连通')
    return
  }
  if (enabledChannelCount(row) === 0) {
    ElMessage.warning('请先点「配平台」启用至少一个平台，再测连通')
    return
  }
  currentProvider.value = row
  testResult.value = null
  tForm.productId = ''
  const first = (row.channels || []).find((item: any) => item.enabled === 1)
  if (first) {
    tForm.platform = first.platform
  }
  tVisible.value = true
}

async function doTest() {
  if (!currentProvider.value?.hasKey) {
    ElMessage.warning('请先编辑填入 Token，再测连通')
    return
  }
  if (!tForm.productId) {
    return
  }
  testing.value = true
  try {
    const providerId = currentProvider.value.id
    const resp = await http.post(
      `/admin/datasource/providers/${providerId}/test`,
      null,
      { params: { platform: tForm.platform, productId: tForm.productId } },
    )
    testResult.value = resp.data.data
    await load()
    currentProvider.value = providers.value.find((item) => item.id === providerId) || currentProvider.value
  } finally {
    testing.value = false
  }
}

async function applyTestSuggestion() {
  if (!canApplySuggestion.value || !currentProvider.value) {
    return
  }
  const channel = (currentProvider.value.channels || []).find((item: any) => item.platform === tForm.platform)
  if (!channel) {
    ElMessage.warning('这个平台还没配通道，请先点「配平台」保存')
    return
  }
  let mapping: Record<string, string> = {}
  try {
    mapping = channel.reviewMapping ? JSON.parse(channel.reviewMapping) : {}
  } catch {
    mapping = {}
  }
  const suggested = testResult.value.suggestedMapping || {}
  mapping = { ...mapping, ...suggested }
  const payload = {
    ...channel,
    itemsPath: testResult.value.itemsPath || channel.itemsPath,
    reviewMapping: JSON.stringify(mapping),
  }
  applyingSuggestion.value = true
  try {
    await http.put(`/admin/datasource/providers/${currentProvider.value.id}/channels`, payload)
    ElMessage.success('已按样例改好映射，建议再拉一次试试')
    await load()
    currentProvider.value = providers.value.find((item) => item.id === currentProvider.value.id) || currentProvider.value
    await doTest()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.message || '写入失败，请稍后重试')
  } finally {
    applyingSuggestion.value = false
  }
}

onMounted(load)
</script>
