<template>
  <div class="overview-charts">
    <div class="overview-stats">
      <div class="overview-stat">
        <strong>{{ overview?.imported ?? 0 }} / {{ overview?.countedAll ?? 0 }}</strong>
        <span>已导入 / 有效评论</span>
      </div>
      <div class="overview-stat">
        <strong>{{ overview?.counted ?? 0 }}</strong>
        <span>{{ monthPrefix }}有效评论</span>
      </div>
      <div class="overview-stat">
        <strong>{{ overview?.analyzed ?? 0 }}</strong>
        <span>{{ monthPrefix }}已分析</span>
      </div>
    </div>

    <p v-if="!hasSentiment" class="muted">还没有分析结果。导入后点「清洗并分析」。</p>

    <template v-else>
      <section class="overview-block">
        <h3>情感分布</h3>
        <div class="overview-mix" role="img" :aria-label="sentimentAria">
          <i v-if="overview && overview.neg > 0" class="is-neg" :style="{ flexGrow: overview.neg }" />
          <i v-if="overview && overview.neu > 0" class="is-neu" :style="{ flexGrow: overview.neu }" />
          <i v-if="overview && overview.pos > 0" class="is-pos" :style="{ flexGrow: overview.pos }" />
        </div>
        <div class="overview-mix-legend">
          <span v-if="negPct > 0" class="is-neg">负向 {{ overview?.neg || 0 }}（{{ negPct }}%）</span>
          <span v-if="neuPct > 0" class="is-neu">中性 {{ overview?.neu || 0 }}（{{ neuPct }}%）</span>
          <span v-if="posPct > 0" class="is-pos">正向 {{ overview?.pos || 0 }}（{{ posPct }}%）</span>
        </div>
      </section>

      <section class="overview-block">
        <h3>方面分布</h3>
        <p v-if="!aspectRows.length" class="muted">有效评论里还没有方面命中。</p>
        <ul v-else class="overview-aspects" aria-label="方面分布">
          <li v-for="row in aspectRows" :key="row.name">
            <button type="button" class="overview-aspect" @click="emit('select-aspect', row.name)">
              <span class="overview-aspect-name">{{ row.name }}</span>
              <span class="overview-aspect-rail" aria-hidden="true">
                <span class="overview-aspect-track" :style="{ width: pct(row.total, aspectMax) }">
                  <i v-if="row.neg" class="is-neg" :style="{ flexGrow: row.neg }" />
                  <i v-if="row.neu" class="is-neu" :style="{ flexGrow: row.neu }" />
                  <i v-if="row.pos" class="is-pos" :style="{ flexGrow: row.pos }" />
                </span>
              </span>
              <em>
                {{ row.total }}
                <small v-if="row.neg">负 {{ row.neg }}</small>
              </em>
            </button>
          </li>
        </ul>
      </section>

      <section class="overview-block">
        <h3>按月情感</h3>
        <p v-if="!monthRows.length" class="muted">评论没有时间，无法按月看走势。</p>
        <div v-else class="overview-months" role="list">
          <button
            v-for="row in monthRows"
            :key="row.label"
            type="button"
            class="overview-month"
            :class="{ 'is-on': selectedMonth === row.label }"
            role="listitem"
            @click="emit('select-month', row.label)"
          >
            <span class="overview-month-rail" aria-hidden="true">
              <span class="overview-month-stack" :style="{ height: monthHeight(row.total) }">
                <i v-if="row.neg" class="is-neg" :style="{ flexGrow: row.neg }" />
                <i v-if="row.neu" class="is-neu" :style="{ flexGrow: row.neu }" />
                <i v-if="row.pos" class="is-pos" :style="{ flexGrow: row.pos }" />
              </span>
            </span>
            <strong>{{ row.total }}</strong>
            <span>{{ monthShort(row.label) }}</span>
            <em v-if="selectedMonth === row.label">当前</em>
          </button>
        </div>
        <p class="muted overview-month-hint">只展示有评论的月份；柱高比声量，柱内色块比正负结构。点月份可切换洞察月。</p>
      </section>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'

type AspectItem = { name: string; total: number; pos: number; neg: number; neu: number }
type MonthItem = { label: string; pos: number; neg: number; neu: number }
type Overview = {
  imported: number
  countedAll: number
  counted: number
  analyzed: number
  pos: number
  neg: number
  neu: number
  aspects?: AspectItem[]
  months?: MonthItem[]
}

const props = defineProps<{ overview: Overview | null; selectedMonth?: string }>()
const emit = defineEmits<{ 'select-aspect': [name: string]; 'select-month': [month: string] }>()

const monthPrefix = computed(() => {
  const match = String(props.selectedMonth || '').match(/^(\d{4})-(\d{2})$/)
  if (!match) return ''
  return `${Number(match[2])}月`
})

const hasSentiment = computed(() => {
  const o = props.overview
  return Boolean(o && o.pos + o.neg + o.neu > 0)
})

const sentimentTotal = computed(() => {
  const o = props.overview
  if (!o) return 0
  return o.pos + o.neg + o.neu
})

function share(n: number) {
  const total = sentimentTotal.value
  if (!total) return 0
  return Math.round((n * 100) / total)
}

const negPct = computed(() => share(props.overview?.neg || 0))
const neuPct = computed(() => share(props.overview?.neu || 0))
const posPct = computed(() => share(props.overview?.pos || 0))

const sentimentAria = computed(() =>
  `负向 ${negPct.value}%，中性 ${neuPct.value}%，正向 ${posPct.value}%`
)

const aspectRows = computed(() =>
  (props.overview?.aspects || [])
    .filter((item) => item.total > 0)
    .slice()
    .sort((a, b) => b.neg - a.neg || b.total - a.total)
    .slice(0, 8)
)

const aspectMax = computed(() => Math.max(1, ...aspectRows.value.map((row) => row.total)))

const monthRows = computed(() =>
  (props.overview?.months || []).filter((item) => item.pos + item.neg + item.neu > 0)
)

const monthMax = computed(() =>
  Math.max(1, ...monthRows.value.map((row) => row.pos + row.neg + row.neu))
)

function pct(part: number, max: number) {
  if (!part || !max) return '0%'
  return Math.max(8, Math.round((part / max) * 100)) + '%'
}

function monthHeight(total: number) {
  const h = Math.round((Math.max(total, 0) / monthMax.value) * 88)
  return Math.max(14, h) + 'px'
}

function monthShort(raw: string) {
  const match = String(raw || '').match(/^(\d{4})-(\d{2})$/)
  if (!match) return raw
  return `${Number(match[2])}月`
}
</script>
