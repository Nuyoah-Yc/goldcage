import { ApiError } from '@/api'
import { pushToast } from './toast'

/** 逐条执行批量操作，互不影响，最后汇总结果。调用方无论成败都应重新加载列表：可能已经成功了一部分。 */
export async function runBatch<T>(items: T[], action: (item: T) => Promise<unknown>, verb: string, unit: string) {
  const results = await Promise.allSettled(items.map(action))
  const failures = results.filter((item): item is PromiseRejectedResult => item.status === 'rejected')
  const done = items.length - failures.length
  if (!failures.length) return pushToast(`已${verb} ${done} ${unit}`)
  const reason = failures[0].reason instanceof ApiError ? `：${failures[0].reason.message}` : ''
  pushToast(done ? `已${verb} ${done} ${unit}，另有 ${failures.length} ${unit}没有成功${reason}` : `${verb}失败${reason}`, 'danger')
}
