import { computed, ref, shallowRef } from 'vue'
import { desktopApi, type EngineView, type RuntimeSnapshot, type RuntimeView } from './api'
import { useLiveStream } from './live'
import { pushSample } from './utils/format'

/** 每台桌面最近两分钟的读数，用于画走势 */
export interface UsageHistory {
  cpu: number[]
  memory: number[]
  rx: number[]
  tx: number[]
}

/** 管理端的桌面实时状态，以及由它累积的走势和合计。 */
export function useDesktopRuntime() {
  const engine = shallowRef<EngineView | null>(null)
  const runtimes = shallowRef(new Map<number, RuntimeView>())
  const histories = shallowRef(new Map<number, UsageHistory>())
  /** 收到第一次推送之前为 false，页面先用列表接口带回的状态 */
  const ready = ref(false)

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

  const { link } = useLiveStream(desktopApi.stream, apply)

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
