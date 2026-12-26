import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { ApiError } from '@/api'
import { desktopApi, type EngineView, type RuntimeSnapshot, type RuntimeView } from './api'
import { createSseParser } from './utils/sse'
import { pushSample } from './utils/format'

export type LinkState = 'connecting' | 'live' | 'offline'

/** 每台桌面最近两分钟的读数，用于画走势 */
export interface UsageHistory {
  cpu: number[]
  memory: number[]
  rx: number[]
  tx: number[]
}

/** 后端每 15 秒至少发一次心跳，超过这个时间没有任何内容说明连接已经失效 */
const SILENCE_LIMIT = 40_000
/** 页面切到后台一段时间后断开，回来时重连 */
const HIDDEN_GRACE = 30_000

/**
 * 桌面实时状态：保持一条推送连接，断开后自动重连。
 * 页面离开、长时间不可见时断开，后端随之停止采样。
 */
export function useDesktopRuntime() {
  const link = ref<LinkState>('connecting')
  const engine = shallowRef<EngineView | null>(null)
  const runtimes = shallowRef(new Map<number, RuntimeView>())
  const histories = shallowRef(new Map<number, UsageHistory>())
  /** 收到第一次推送之前为 false，页面先用列表接口带回的状态 */
  const ready = ref(false)

  let controller: AbortController | null = null
  let retryTimer = 0
  let silenceTimer = 0
  let hiddenTimer = 0
  let failures = 0
  let stopped = false

  function apply(snapshot: RuntimeSnapshot) {
    engine.value = snapshot.engine
    const next = new Map(snapshot.instances.map(item => [item.id, item]))
    const traces = new Map<number, UsageHistory>()
    for (const item of snapshot.instances) {
      const old = histories.value.get(item.id)
      if (!item.usage) continue
      const base = old ?? { cpu: [], memory: [], rx: [], tx: [] }
      const { cpuPercent, memoryBytes, memoryLimitBytes, rxRate, txRate } = item.usage
      // 状态变化会触发额外推送，读数没更新时不重复记录
      const repeated = old && runtimes.value.get(item.id)?.usage?.at === item.usage.at
      traces.set(item.id, repeated ? base : {
        cpu: pushSample(base.cpu, cpuPercent),
        memory: pushSample(base.memory, memoryLimitBytes ? (memoryBytes / memoryLimitBytes) * 100 : 0),
        rx: pushSample(base.rx, rxRate),
        tx: pushSample(base.tx, txRate),
      })
    }
    histories.value = traces
    runtimes.value = next
    ready.value = true
  }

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
      const response = await desktopApi.stream(current.signal)
      const reader = response.body!.pipeThrough(new TextDecoderStream()).getReader()
      const parse = createSseParser()
      watchSilence(current)
      for (;;) {
        const { done, value } = await reader.read()
        if (done) break
        watchSilence(current)
        for (const item of parse(value)) {
          if (item.event !== 'snapshot') continue
          apply(JSON.parse(item.data) as RuntimeSnapshot)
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

  const totals = computed(() => {
    const list = [...runtimes.value.values()]
    const sum = (pick: (item: RuntimeView) => number) => list.reduce((total, item) => total + pick(item), 0)
    return {
      count: list.length,
      running: list.filter(item => item.status === 'running').length,
      error: list.filter(item => item.status === 'error' || item.error).length,
      cpuCores: sum(item => item.usage?.cpuCores ?? 0),
      memoryBytes: sum(item => item.usage?.memoryBytes ?? 0),
    }
  })

  return { link, engine, runtimes, histories, ready, totals }
}
