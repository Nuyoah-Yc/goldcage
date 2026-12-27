import { crudPage, httpClient, type QueryParams } from '@/api'
import type { DesktopEndpoint } from './utils/address'

/** 桌面的整体状态，与后端 DesktopStatus 一致 */
export type DesktopStatus = 'not_created' | 'starting' | 'running' | 'stopping' | 'stopped' | 'error' | 'removing' | 'backing_up' | 'restoring' | 'unknown'

/** 上网方式；socks5 和 http 在页面上合称「上游代理」 */
export type ProxyType = 'socks5' | 'http' | 'subscription' | 'direct'

/** 订阅里的节点；tested 为 true 而没有延迟表示连不上 */
export interface ProxyNode {
  name: string
  /** 协议，如 Vless、Hysteria2 */
  type: string
  delayMs: number | null
  tested: boolean
}

export interface SubscriptionView {
  nodes: ProxyNode[]
  /** 正在使用的节点；自动选择时为选中的那个 */
  current: string | null
  updatedAt: string | null
  /** 流量和到期时间，机场没有提供时为空 */
  usedBytes: number | null
  totalBytes: number | null
  expiresAt: string | null
  /** 需要处理的问题 */
  problem: string | null
  /** 重新测速时，到时间还没有新结果的节点数；它们的延迟是上次的 */
  untested: number
}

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

/** 桌面在虚拟网络里的地址；加入同一个网络的设备，在任何地方都能用它打开 */
export interface DesktopNetwork {
  /** 网络 ID，设备用它加入 */
  id: string
  ip: string
  port: number
  path: string
  /** off：桌面没有运行；failed：一直连不上，或网络已被删除 */
  state: 'off' | 'connecting' | 'connected' | 'failed'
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
  /** 访问地址；连不上 Docker 时为空 */
  endpoint: DesktopEndpoint | null
  /** 没有加入虚拟网络时为空 */
  network: DesktopNetwork | null
  gateway: ContainerView | null
  desktop: ContainerView | null
  /** 订阅代理；用其他方式上网时为空 */
  proxy: ContainerView | null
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

/** 桌面的使用人；active 为 false 表示账号已停用 */
export interface DesktopUser {
  userId: number
  nickname: string | null
  username: string
  active: boolean
}

export interface DesktopRow {
  id: number
  /** 随机标识，备份据此认出来源桌面 */
  instanceKey: string
  /** 桌面名称 */
  name: string
  remark: string | null
  hostname: string
  timezone: string
  hardwareKey: string | null
  pageTitle: string
  /** 显示缩放倍率：1 普通屏，2 高分屏 */
  scale: number
  memoryMb: number
  /** CPU 上限（核），为空不限制 */
  cpuLimit: number | null
  /** 是否允许局域网访问 */
  lanAccess: boolean
  allowedOrigins: string | null
  loginUser: string
  proxyType: ProxyType
  proxyHost: string | null
  proxyPort: number | null
  proxyUsername: string | null
  proxyPasswordSet: boolean
  /** 订阅链接的域名；完整链接相当于密码，后端不返回 */
  subscriptionHost: string | null
  /** 选定的节点，为空表示自动选择 */
  proxyNode: string | null
  /** 是否允许桌面访问宿主机与局域网 */
  hostAccess: boolean
  microphone: boolean
  webcam: boolean
  /** 加入的虚拟网络，以及在里面的地址 */
  networkId: string | null
  networkIp: string | null
  /** 保存这台桌面全部文件的数据卷 */
  dataVolume: string
  /** 等待合并进数据卷的旧目录，每行一个；重建容器后为空 */
  importSources: string | null
  /** 接入的 Compose 项目；按数据库配置重建后为空 */
  composeProject: string | null
  createBy: string
  createTime: string
  updateTime: string
  users: DesktopUser[]
  runtime: RuntimeView | null
}

export interface DesktopWriteRequest {
  name?: string
  remark?: string
  hostname?: string
  timezone?: string
  /** 留空恢复默认，不传保留现有硬件配置标识。 */
  hardwareKey?: string
  pageTitle?: string
  scale?: number
  memoryMb?: number
  /** 0 表示不限制 */
  cpuLimit?: number
  lanAccess?: boolean
  allowedOrigins?: string
  loginUser?: string
  /** 新增时留空自动生成，修改时留空表示不变 */
  loginPassword?: string
  proxyType?: ProxyType
  proxyHost?: string
  proxyPort?: number
  proxyUsername?: string
  proxyPassword?: string
  /** 修改时不传表示不变 */
  subscriptionUrl?: string
  /** 空字符串表示自动选择；桌面在运行时立即切换，不用重启 */
  proxyNode?: string
  hostAccess?: boolean
  microphone?: boolean
  webcam?: boolean
  /** 加入的虚拟网络，空字符串表示退出；不传表示不变 */
  networkId?: string
  /** 使用人，整体替换；不传表示不变 */
  userIds?: number[]
  /** 继续使用已删除桌面保留下来的数据（仅新增） */
  retained?: number
  start?: boolean
}

export interface DesktopOptions {
  /** 全部桌面共用的镜像；available 为 false 表示本机还没有构建 */
  image: { name: string; available: boolean }
  /** 可以引用的硬件配置，来自「参数配置」中的 desktop.hardware.<标识> */
  hardware: Array<{ key: string; name: string }>
  /** 删除桌面时保留、可以继续使用的数据；id 为原来的桌面 */
  retained: Array<{ id: number; name: string; volume: string }>
  /** 可以分配的账号；没有分配权限时为空 */
  users: Array<{ id: number; nickname: string | null; username: string }> | null
  /** 可以加入的虚拟网络；为空表示虚拟网络服务不可用，或者没有新增和编辑桌面的权限 */
  networks: Array<{ id: string; name: string; subnet: string | null }> | null
  defaults: {
    hostname: string
    timezone: string
    scale: number
    memoryMb: number
    proxyType: ProxyType
    proxyHost: string | null
    proxyPort: number | null
    networkId: string | null
  }
}

export interface DesktopConnection {
  loginUser: string
  loginPassword: string
  endpoint: DesktopEndpoint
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

/** 使用人看到的桌面，不含代理、镜像和原始错误 */
export interface MyDesktop {
  id: number
  name: string
  status: DesktopStatus
  /** 正在执行的步骤 */
  step: string | null
  /** 需要使用人知道的问题 */
  problem: string | null
  startedAt: string | null
  /** 重启后会应用管理员改过的设置 */
  pendingRestart: boolean
  endpoint: DesktopEndpoint | null
  network: DesktopNetwork | null
  usage: { cpuPercent: number; memoryBytes: number; memoryLimitBytes: number } | null
}

export interface MyDesktopSnapshot {
  /** false 表示后台暂时连不上 Docker */
  available: boolean
  desktops: MyDesktop[]
  at: string
}

const BASE = '/desktop/instances'
const MINE = '/my/desktops'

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
  /** 保存之前读取节点并测速，要等十几秒；不填链接时用桌面已保存的 */
  previewSubscription: (body: { url?: string; id?: number }) => httpClient.post<SubscriptionView>('/desktop/subscription/preview', body),
  /** 桌面没有在运行，或没有使用订阅时为空 */
  subscription: (id: number) => httpClient.get<SubscriptionView | null>(`${BASE}/${id}/subscription`),
  testNodes: (id: number) => httpClient.post<SubscriptionView>(`${BASE}/${id}/subscription/test`),
  refreshSubscription: (id: number) => httpClient.post<SubscriptionView>(`${BASE}/${id}/subscription/refresh`),
  logs: (id: number, target: 'desktop' | 'gateway' | 'network', tail = 300) => httpClient.get<string>(`${BASE}/${id}/logs`, { target, tail }),
  screen: (id: number) => httpClient.download(`${BASE}/${id}/screen`),
  stream: (signal: AbortSignal) => httpClient.open('/desktop/runtime/stream', signal),
  notice: () => httpClient.get<{ defaultPassword: boolean }>('/desktop/notice'),
  candidates: () => httpClient.get<AdoptionCandidate[]>('/desktop/adoption'),
  adopt: (project: string, name: string) => httpClient.post<{ id: number; notes: string[] }>('/desktop/adoption', { project, name }),
}

/** 「我的桌面」：只能操作分配给自己的桌面，不需要权限码 */
export const myDesktopApi = {
  operate: (id: number, action: DesktopAction) => httpClient.post<void>(`${MINE}/${id}/${action}`),
  connection: (id: number) => httpClient.post<DesktopConnection>(`${MINE}/${id}/connection`),
  screen: (id: number) => httpClient.download(`${MINE}/${id}/screen`),
  stream: (signal: AbortSignal) => httpClient.open(`${MINE}/stream`, signal),
}
