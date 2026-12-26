import { onBeforeUnmount, onMounted, ref } from 'vue'
import { ApiError } from '@/api'
import { createSseParser } from './utils/sse'

export type LinkState = 'connecting' | 'live' | 'offline'

/** 后端每 15 秒至少发一次心跳，超过这个时间没有任何内容说明连接已经失效 */
const SILENCE_LIMIT = 40_000
/** 页面切到后台一段时间后断开，回来时重连 */
const HIDDEN_GRACE = 30_000

/**
 * 保持一条推送连接，断开后自动重连；每收到一次完整状态就交给 apply。
 * 页面离开、长时间不可见时断开，后端随之停止采样。
 */
export function useLiveStream<T>(open: (signal: AbortSignal) => Promise<Response>, apply: (snapshot: T) => void) {
  const link = ref<LinkState>('connecting')

  let controller: AbortController | null = null
  let retryTimer = 0
  let silenceTimer = 0
  let hiddenTimer = 0
  let failures = 0
  let stopped = false

  function watchSilence(current: AbortController) {
    window.clearTimeout(silenceTimer)
    silenceTimer = window.setTimeout(() => current.abort(), SILENCE_LIMIT)
  }

  async function connect() {
    window.clearTimeout(retryTimer)
    if (stopped || controller) return
    const current = new AbortController()
    controller = current
    if (link.value !== 'live') link.value = 'connecting'
    try {
      const response = await open(current.signal)
      const reader = response.body!.pipeThrough(new TextDecoderStream()).getReader()
      const parse = createSseParser()
      watchSilence(current)
      for (;;) {
        const { done, value } = await reader.read()
        if (done) break
        watchSilence(current)
        for (const item of parse(value)) {
          if (item.event !== 'snapshot') continue
          apply(JSON.parse(item.data) as T)
          link.value = 'live'
          failures = 0
        }
      }
    } catch (error) {
      // 登录失效和没有权限时重试没有意义，401 由统一处理跳转登录页
      if (error instanceof ApiError && (error.status === 401 || error.status === 403)) stopped = true
      failures += 1
    } finally {
      window.clearTimeout(silenceTimer)
      if (controller === current) controller = null
    }
    if (stopped || document.hidden) {
      link.value = 'offline'
      return
    }
    // 后端定期结束连接属于正常情况，立即重连且不改变显示；连续失败时逐渐拉长间隔
    if (failures) link.value = failures > 1 ? 'offline' : 'connecting'
    retryTimer = window.setTimeout(connect, failures ? Math.min(15_000, 1000 * 2 ** (failures - 1)) : 50)
  }

  function disconnect() {
    window.clearTimeout(retryTimer)
    controller?.abort()
  }

  function onVisibility() {
    window.clearTimeout(hiddenTimer)
    if (document.hidden) hiddenTimer = window.setTimeout(disconnect, HIDDEN_GRACE)
    else connect()
  }

  onMounted(() => {
    document.addEventListener('visibilitychange', onVisibility)
    connect()
  })
  onBeforeUnmount(() => {
    stopped = true
    document.removeEventListener('visibilitychange', onVisibility)
    window.clearTimeout(hiddenTimer)
    window.clearTimeout(silenceTimer)
    disconnect()
  })

  return { link }
}
