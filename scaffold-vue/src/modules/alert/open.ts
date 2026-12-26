import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ApiError } from '@/api'
import { pushToast } from '@/composables/toast'
import { hasPermission } from '@/directives/permission'
import { alertApi, type AlertRow } from './api'
import { newAlerts } from './utils/format'

const INTERVAL = 30_000

/** 还没有恢复的告警数量；顶栏的铃铛和告警页共用 */
export const openCount = ref(0)
let known: AlertRow[] | null = null

export async function refreshOpenAlerts() {
  const data = await alertApi.open()
  const fresh = newAlerts(known, data.items)
  known = data.items
  openCount.value = data.count
  if (fresh.length) pushToast(fresh.length > 1 ? `新增 ${fresh.length} 条故障告警` : `${fresh[0].title}：${fresh[0].target}`, 'danger')
}

/** 页面可见时定期查询；切到后台时停下，回来立即补查一次。 */
export function useOpenAlerts() {
  let timer = 0
  let stopped = false

  async function poll() {
    window.clearTimeout(timer)
    if (stopped || document.hidden) return
    if (hasPermission('alert:record:list')) {
      try {
        await refreshOpenAlerts()
      } catch (error) {
        // 登录失效由统一处理跳转；其他失败等下一轮，不打扰用户
        if (error instanceof ApiError && error.status === 401) return
      }
    }
    if (!stopped) timer = window.setTimeout(poll, INTERVAL)
  }

  onMounted(() => {
    // 换了账号登录时，不沿用上一个账号看到的告警
    known = null
    openCount.value = 0
    document.addEventListener('visibilitychange', poll)
    poll()
  })
  onBeforeUnmount(() => {
    stopped = true
    document.removeEventListener('visibilitychange', poll)
    window.clearTimeout(timer)
  })
}
