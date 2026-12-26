import { formatSize } from '../../../utils/file.ts'
import type { DesktopNetwork, DesktopStatus } from '../api.ts'

export interface StatusMeta {
  label: string
  tone: 'ok' | 'info' | 'danger' | 'neutral'
  /** 正在变化，页面显示动效并禁用相关操作 */
  busy?: boolean
}

export const STATUS: Record<DesktopStatus, StatusMeta> = {
  running: { label: '运行中', tone: 'ok' },
  starting: { label: '启动中', tone: 'info', busy: true },
  stopping: { label: '停止中', tone: 'info', busy: true },
  removing: { label: '删除中', tone: 'info', busy: true },
  backing_up: { label: '备份中', tone: 'info', busy: true },
  restoring: { label: '恢复中', tone: 'info', busy: true },
  error: { label: '异常', tone: 'danger' },
  stopped: { label: '已停止', tone: 'neutral' },
  not_created: { label: '未创建', tone: 'neutral' },
  unknown: { label: '未知', tone: 'neutral' },
}

export const NETWORK_STATE: Record<DesktopNetwork['state'], string> = {
  off: '桌面启动后连接',
  connecting: '正在连接',
  connected: '已连接',
  failed: '没有连上',
}

/** 各状态下可以执行的操作；启动和备份可以随时打断，恢复中途停下会损坏数据，所以不行。 */
export function allowedActions(status: DesktopStatus) {
  return {
    open: status === 'running',
    start: status === 'stopped' || status === 'not_created' || status === 'error',
    stop: status === 'running' || status === 'starting' || status === 'backing_up' || status === 'error',
    restart: status === 'running' || status === 'error',
    remove: status !== 'removing' && status !== 'restoring',
    /** 备份和恢复；未知状态说明连不上 Docker */
    archive: status === 'running' || status === 'stopped' || status === 'not_created' || status === 'error',
  }
}

/** 使用人可以执行的操作：备份由管理员发起，使用人不能停止它。 */
export function myActions(status: DesktopStatus) {
  const { open, start, stop, restart } = allowedActions(status)
  return { open, start, stop: stop && status !== 'backing_up', restart }
}

export const formatRate = (bytesPerSecond: number) => `${formatSize(Math.round(bytesPerSecond))}/s`

export const formatGb = (bytes: number) => (bytes / 1024 ** 3).toFixed(1)

/** 运行时长：不足一分钟显示秒，之后只保留两级单位 */
export function formatUptime(startedAt: string | null, now: number) {
  if (!startedAt) return ''
  const seconds = Math.max(0, Math.floor((now - Date.parse(startedAt)) / 1000))
  if (seconds < 60) return `${seconds} 秒`
  const minutes = Math.floor(seconds / 60)
  if (minutes < 60) return `${minutes} 分钟`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return minutes % 60 ? `${hours} 小时 ${minutes % 60} 分` : `${hours} 小时`
  const days = Math.floor(hours / 24)
  return hours % 24 ? `${days} 天 ${hours % 24} 小时` : `${days} 天`
}

const clockTime = (iso: string) => {
  const date = new Date(iso)
  return [date.getHours(), date.getMinutes(), date.getSeconds()].map(n => String(n).padStart(2, '0')).join(':')
}

/** 日志行的引擎时间戳是 UTC，换成本地的时分秒，并清除终端颜色码 */
export function readableLogs(text: string) {
  return text
    // eslint-disable-next-line no-control-regex
    .replace(/\u001b\[[0-9;]*[A-Za-z]/g, '')
    .replace(/^(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)\.\d+Z /gm, (_, time: string) => `${clockTime(`${time}Z`)}  `)
}

/** 定长历史：追加一个读数，超出长度时丢掉最早的 */
export function pushSample(series: number[], value: number, size = 60) {
  return [...series, value].slice(-size)
}

/** 折线与面积路径，坐标系为 100 × 100；点数不足时靠右对齐，新数据从右侧进入 */
export function sparkPath(values: number[], max: number, size = 60) {
  if (!values.length) return { line: '', area: '' }
  const step = 100 / (size - 1)
  const start = 100 - (values.length - 1) * step
  const points = values.map((v, i) => `${(start + i * step).toFixed(2)},${(100 - (Math.min(Math.max(v, 0), max) / (max || 1)) * 100).toFixed(2)}`)
  const line = `M${points.join(' L')}`
  return { line, area: `${line} L100,100 L${start.toFixed(2)},100 Z` }
}

/** 使用人的名字，多个用顿号隔开；没有分配时为空 */
export const userNames = (users: Array<{ nickname: string | null; username: string }>) => users.map(user => user.nickname || user.username).join('、')
