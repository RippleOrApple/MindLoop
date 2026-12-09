import { ref } from 'vue'
import { api } from './api'

export type Topic = { topic: string; totalCount: number; dueReviewCount: number }
export const dueCount = ref<number | null>(null)
export const notices = ref<{ id: number; text: string; error: boolean }[]>([])
let nextId = 0
let latestTopics = 0

/** 读取专题，同时更新导航栏的到期复习数量。 */
export async function loadTopics() {
  const request = ++latestTopics
  const rows = await api<Topic[]>('/questions/topics')
  if (request === latestTopics) dueCount.value = rows.reduce((sum, row) => sum + Number(row.dueReviewCount), 0)
  return rows
}

/** 移除已读提示。 */
export function dismiss(id: number) {
  notices.value = notices.value.filter(item => item.id !== id)
}

/** 显示短暂的操作结果，错误消息多保留几秒。 */
export function notify(message: unknown, error = false) {
  const id = ++nextId
  notices.value.push({ id, text: message instanceof Error ? message.message : String(message), error })
  setTimeout(() => dismiss(id), error ? 7500 : 4500)
}
