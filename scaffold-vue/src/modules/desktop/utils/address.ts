/* 桌面访问地址：由「监听范围 + 端口 + 当前打开后台的地址」决定。 */
export interface DesktopPorts {
  httpPort: number
  httpsPort: number | null
  lanAccess: boolean
}

export interface DesktopAddress {
  url: string
  /** 当前设备能否直接打开；不能时 reason 说明原因 */
  reachable: boolean
  reason?: string
}

const LOOPBACK = new Set(['localhost', '127.0.0.1', '[::1]', '::1'])

export const isLoopback = (hostname: string) => LOOPBACK.has(hostname.toLowerCase())

/** 本机打开用 HTTP；从其他设备打开时优先 HTTPS，浏览器只在 HTTPS 下允许剪贴板、麦克风等功能。 */
export function desktopAddress(ports: DesktopPorts, hostname: string): DesktopAddress {
  if (isLoopback(hostname)) return { url: `http://127.0.0.1:${ports.httpPort}/`, reachable: true }
  if (!ports.lanAccess) {
    return { url: `http://127.0.0.1:${ports.httpPort}/`, reachable: false, reason: '这台桌面只允许在它所在的电脑上打开，可在编辑中改为「局域网」' }
  }
  return ports.httpsPort
    ? { url: `https://${hostname}:${ports.httpsPort}/`, reachable: true }
    : { url: `http://${hostname}:${ports.httpPort}/`, reachable: true }
}

/** 把登录信息写进地址，浏览器会直接完成登录，不再弹出账号密码框；地址栏里不会显示它们。 */
export function withLogin(url: string, user: string, password: string) {
  const target = new URL(url)
  target.username = encodeURIComponent(user)
  target.password = encodeURIComponent(password)
  return target.toString()
}
