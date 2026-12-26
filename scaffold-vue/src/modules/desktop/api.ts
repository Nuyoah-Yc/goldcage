import { crudPage, httpClient, type QueryParams } from '@/api'

/** 桌面的整体状态，与后端 DesktopStatus 一致 */
export type DesktopStatus = 'not_created' | 'starting' | 'running' | 'stopping' | 'stopped' | 'error' | 'removing' | 'backing_up' | 'restoring' | 'unknown'

export type ProxyType = 'socks5' | 'http' | 'direct'

export interface ContainerView {
  name: string
  state: string
  health: string | null
  image: string
  startedAt: string | null
}

export interface UsageView {
  /** 占可用 CPU 的百分比，0–100 */
  cpuPercent: number
  /** 使用的 CPU 核数 */
  cpuCores: number
  memoryBytes: number
  memoryLimitBytes: number
  /** 下载 / 上传速率，字节每秒 */
  rxRate: number
  txRate: number
  at: string
}

export interface RuntimeView {
  id: number
  status: DesktopStatus
  /** 正在执行的步骤，或处于等待、异常状态的原因 */
  step: string | null
  /** 最近一次操作失败的原因 */
  error: string | null
  warning: string | null
  startedAt: string | null
  /** 配置已修改，重启后才生效 */
  pendingRestart: boolean
  /** 镜像已重新构建，重启后才使用 */
  imageOutdated: boolean
  gateway: ContainerView | null
  desktop: ContainerView | null
  usage: UsageView | null
}

export interface EngineView {
  available: boolean
  message: string | null
  version: string | null
  cpus: number | null
  memoryBytes: number | null
}

export interface RuntimeSnapshot {
  engine: EngineView
  instances: RuntimeView[]
  at: string
}

export interface DesktopRow {
  id: number
  /** 随机标识，备份据此认出来源桌面 */
  instanceKey: string
  /** 桌面名称 */
  name: string
  remark: string | null
  image: string
  hostname: string
  timezone: string
  pageTitle: string
  /** 显示缩放倍率：1 普通屏，2 高分屏 */
  scale: number
  memoryMb: number
  /** CPU 上限（核），为空不限制 */
  cpuLimit: number | null
  /** 是否允许局域网访问 */
  lanAccess: boolean
  httpPort: number
  httpsPort: number | null
  allowedOrigins: string | null
  loginUser: string
  proxyType: ProxyType
  proxyHost: string | null
  proxyPort: number | null
  proxyUsername: string | null
  proxyPasswordSet: boolean
  /** 是否允许桌面访问宿主机与局域网 */
  hostAccess: boolean
  microphone: boolean
  webcam: boolean
  homeSource: string
  skillsSource: string
  desktopSource: string
  downloadsSource: string
  codeSource: string
  /** 接入的 Compose 项目；按数据库配置重建后为空 */
  composeProject: string | null
  createBy: string
  createTime: string
  updateTime: string
  runtime: RuntimeView | null
}

export interface DesktopWriteRequest {
  name?: string
  remark?: string
  image?: string
  hostname?: string
  timezone?: string
  pageTitle?: string
  scale?: number
  memoryMb?: number
  /** 0 表示不限制 */
  cpuLimit?: number
  lanAccess?: boolean
  httpPort?: number
  /** 0 表示不开放 */
  httpsPort?: number
  allowedOrigins?: string
  loginUser?: string
  /** 新增时留空自动生成，修改时留空表示不变 */
  loginPassword?: string
  proxyType?: ProxyType
  proxyHost?: string
  proxyPort?: number
  proxyUsername?: string
  proxyPassword?: string
  hostAccess?: boolean
  microphone?: boolean
  webcam?: boolean
  homeSource?: string
  skillsSource?: string
  desktopSource?: string
  downloadsSource?: string
  codeSource?: string
  start?: boolean
}

export interface DesktopOptions {
  images: Array<{ name: string; sizeBytes: number; createdAt: string }>
  defaults: {
    image: string | null
    hostname: string
    timezone: string
    scale: number
    memoryMb: number
    httpPort: number
    proxyType: ProxyType
    proxyHost: string | null
    proxyPort: number | null
  }
}

export interface DesktopConnection {
  loginUser: string
  loginPassword: string
  httpPort: number
  httpsPort: number | null
  lanAccess: boolean
}

export interface AdoptionCandidate {
  project: string
  hostname: string
  image: string
  status: DesktopStatus
  httpPort: number
  lanAccess: boolean
  /** 原来的项目目录 */
  directory: string | null
}

export interface NetworkCheck {
  online: boolean
  latencyMs: number | null
  detail: string | null
}

export interface DesktopBackup {
  key: string
  /** 备份时的桌面名称，桌面可能已改名或删除 */
  desktopName: string
  desktopKey: string
  createdAt: string
  operator: string
  remark: string | null
  sizeBytes: number
  /** 包含的目录，如「用户数据」 */
  targets: string[]
}

/** RECORD 只移出管理；CONTAINER 删除容器、保留数据；DATA 连同数据卷一起删除 */
export type RemoveScope = 'RECORD' | 'CONTAINER' | 'DATA'
export type DesktopAction = 'start' | 'stop' | 'restart'

const BASE = '/desktop/instances'

export const desktopApi = {
  ...crudPage<DesktopRow, DesktopWriteRequest>(httpClient, BASE),
  export: (query?: QueryParams) => httpClient.download(`${BASE}/export`, query),
  options: () => httpClient.get<DesktopOptions>(`${BASE}/options`),
  /** restartRequired 说明新配置是否要重启桌面才生效 */
  save: (id: number, body: DesktopWriteRequest) => httpClient.put<{ restartRequired: boolean }>(`${BASE}/${id}`, body),
  backups: () => httpClient.get<DesktopBackup[]>('/desktop/backups'),
  backup: (id: number, remark: string) => httpClient.post<void>(`${BASE}/${id}/backup`, { remark }),
  restore: (id: number, backup: string) => httpClient.post<void>(`${BASE}/${id}/restore`, { backup }),
  removeBackup: (key: string) => httpClient.delete<void>(`/desktop/backups/${key}`),
  operate: (id: number, action: DesktopAction) => httpClient.post<void>(`${BASE}/${id}/${action}`),
  removeWith: (id: number, scope: RemoveScope) => httpClient.delete<void>(`${BASE}/${id}?scope=${scope}`),
  connection: (id: number) => httpClient.post<DesktopConnection>(`${BASE}/${id}/connection`),
  checkNetwork: (id: number) => httpClient.post<NetworkCheck>(`${BASE}/${id}/network-check`),
  logs: (id: number, target: 'desktop' | 'gateway', tail = 300) => httpClient.get<string>(`${BASE}/${id}/logs`, { target, tail }),
  screen: (id: number) => httpClient.download(`${BASE}/${id}/screen`),
  stream: (signal: AbortSignal) => httpClient.open('/desktop/runtime/stream', signal),
  notice: () => httpClient.get<{ defaultPassword: boolean }>('/desktop/notice'),
  candidates: () => httpClient.get<AdoptionCandidate[]>('/desktop/adoption'),
  adopt: (project: string, name: string) => httpClient.post<{ id: number; notes: string[] }>('/desktop/adoption', { project, name }),
}
