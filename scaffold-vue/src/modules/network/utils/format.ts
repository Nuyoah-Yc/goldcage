import type { NetworkRow } from '../api'

export const DOWNLOAD_URL = 'https://www.zerotier.com/download/'

/** 网络里有什么，如「2 台桌面 · 3 台设备」 */
export function networkSummary(network: Pick<NetworkRow, 'desktops' | 'devices'>) {
  const parts = [network.desktops && `${network.desktops} 台桌面`, network.devices && `${network.devices} 台设备`].filter(Boolean)
  return parts.join(' · ') || '还没有设备'
}

/** 与后端的要求一致；重叠等情况由后端检查 */
export const SUBNET = /^(\d{1,3}\.){3}\d{1,3}\/(1[6-9]|2[0-8])$/
export const IPV4 = /^(\d{1,3}\.){3}\d{1,3}$/
export const DEVICE_ID = /^[0-9a-fA-F]{10}$/
