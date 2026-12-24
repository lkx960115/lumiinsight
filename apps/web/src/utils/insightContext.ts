import { ref } from 'vue'

/** 当前页洞察月份 YYYY-MM；问原评跟月份收窄原评（布局层读，详情页写） */
export const insightMonth = ref('')

export function setInsightMonth(month: string | null | undefined) {
  const raw = String(month || '').trim()
  insightMonth.value = /^\d{4}-\d{2}$/.test(raw) ? raw : ''
}
