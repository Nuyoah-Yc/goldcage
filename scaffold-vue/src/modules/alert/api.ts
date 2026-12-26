import { httpClient, type PageResult, type QueryParams } from '@/api'

/** 问题类型，与后端 AlertKind 一致 */
export type AlertKind = 'engine' | 'desktop' | 'offline' | 'entry' | 'disk' | 'cache' | 'database'
export type AlertChannel = 'none' | 'wecom' | 'dingtalk' | 'feishu' | 'webhook'

export interface AlertRow {
  id: number
  kind: AlertKind
  /** 类型的中文名 */
  title: string
  desktopId: number | null
  target: string
  detail: string
  startedAt: string
  /** 为空表示还没有恢复 */
  resolvedAt: string | null
  /** 已持续的秒数；恢复后为总时长 */
  seconds: number
  noticeState: 'pending' | 'sent' | 'failed' | 'none'
  noticeError: string | null
}

export interface OpenAlerts {
  count: number
  /** 最近几条 */
  items: AlertRow[]
}

export interface AlertSetting {
  channel: AlertChannel
  /** 已保存地址的域名和末尾几位，不含完整地址 */
  urlHint: string | null
  secretSet: boolean
  minFreeGb: number
  checkNetwork: boolean
}

/** 留空的 url 表示沿用已保存的；secret 不传表示不变，空字符串表示清空 */
export interface AlertSettingRequest {
  channel: AlertChannel
  url?: string
  secret?: string
  minFreeGb: number
  checkNetwork: boolean
}

export const alertApi = {
  list: (query?: QueryParams) => httpClient.get<PageResult<AlertRow>>('/alerts', query),
  open: () => httpClient.get<OpenAlerts>('/alerts/open'),
  setting: () => httpClient.get<AlertSetting>('/alerts/setting'),
  saveSetting: (body: AlertSettingRequest) => httpClient.put<void>('/alerts/setting', body),
  test: (body: AlertSettingRequest) => httpClient.post<void>('/alerts/setting/test', body),
}
