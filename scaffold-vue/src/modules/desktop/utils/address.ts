/* 桌面访问地址：由后端给出的端口和路径，加上当前打开后台的地址决定。 */
export interface DesktopEndpoint {
  /** 网页路径，全部桌面共用端口，靠它区分 */
  path: string
  /** 在 Docker 所在的电脑上用 HTTP 打开的端口 */
  localPort: number
  /** 从其他设备用 HTTPS 打开的端口；为空表示只能在本机打开 */
  lanPort: number | null
}

export interface DesktopAddress {
  url: string
  /** 当前设备能否直接打开；不能时说明桌面只允许在本机打开 */
  reachable: boolean
}

const LOOPBACK = new Set(['localhost', '127.0.0.1', '[::1]', '::1'])

export const isLoopback = (hostname: string) => LOOPBACK.has(hostname.toLowerCase())

/** 本机打开用 HTTP；从其他设备打开只能用 HTTPS，否则浏览器不允许解码画面，桌面是黑屏。 */
export function desktopAddress(endpoint: DesktopEndpoint, hostname: string): DesktopAddress {
  const local = `http://127.0.0.1:${endpoint.localPort}${endpoint.path}`
  if (isLoopback(hostname)) return { url: local, reachable: true }
  if (!endpoint.lanPort) {
    return { url: local, reachable: false }
  }
  return { url: `https://${hostname}:${endpoint.lanPort}${endpoint.path}`, reachable: true }
}

/** 从虚拟网络打开的地址，直接连到桌面自己的 HTTPS 端口，不经过统一入口。 */
export const networkAddress = (network: { ip: string; port: number; path: string }) => `https://${network.ip}:${network.port}${network.path}`

/** 把登录信息写进地址，浏览器会直接完成登录，不再弹出账号密码框；地址栏里不会显示它们。 */
export function withLogin(url: string, user: string, password: string) {
  const target = new URL(url)
  target.username = encodeURIComponent(user)
  target.password = encodeURIComponent(password)
  return target.toString()
}
