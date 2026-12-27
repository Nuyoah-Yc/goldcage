import { httpClient, type PageResult, type QueryParams } from '@/api'

export interface NetworkService {
  /** 后端能否管理虚拟网络服务；不能时 message 说明原因 */
  available: boolean
  message: string | null
  version: string | null
  /** 能否连上 ZeroTier 的公共服务器，连不上时新设备加入不了 */
  online: boolean
}

export interface NetworkRow {
  /** 16 位网络 ID，设备用它加入 */
  id: string
  name: string
  subnet: string | null
  /** 新设备是否要批准 */
  approval: boolean
  createdAt: string | null
  /** 已批准的设备，不含桌面 */
  devices: number
  pending: number
  desktops: number
}

export interface NetworkOverview {
  service: NetworkService
  networks: NetworkRow[]
}

export interface DeviceRow {
  /** 10 位设备 ID */
  id: string
  name: string | null
  /** 是桌面时为桌面主键，只能在桌面设置里修改 */
  desktopId: number | null
  approved: boolean
  ip: string | null
  /** 最近几分钟内和虚拟网络服务通信过 */
  online: boolean
  /** 设备连过来的地址，用来辨认；没有直接连到虚拟网络服务时为空，不代表它和桌面之间的连接 */
  source: string | null
  createdAt: string | null
}

/** subnet 留空自动选择，创建后不能修改 */
export interface NetworkWriteRequest {
  name?: string
  subnet?: string
  approval?: boolean
}

/** ip 为空字符串表示自动分配 */
export interface DeviceWriteRequest {
  name?: string
  approved?: boolean
  ip?: string
}

const BASE = '/networks'

export const networkApi = {
  overview: () => httpClient.get<NetworkOverview>(BASE),
  create: (body: NetworkWriteRequest) => httpClient.post<{ id: string }>(BASE, body),
  update: (id: string, body: NetworkWriteRequest) => httpClient.put<void>(`${BASE}/${id}`, body),
  remove: (id: string) => httpClient.delete<void>(`${BASE}/${id}`),
  devices: (id: string, query?: QueryParams) => httpClient.get<PageResult<DeviceRow>>(`${BASE}/${id}/devices`, query),
  /** 设备还没有加入过时会提前登记 */
  saveDevice: (id: string, device: string, body: DeviceWriteRequest) => httpClient.put<void>(`${BASE}/${id}/devices/${device}`, body),
  removeDevice: (id: string, device: string) => httpClient.delete<void>(`${BASE}/${id}/devices/${device}`),
}
