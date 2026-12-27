import { reactive } from 'vue'
import { confirm } from '@/composables/confirm'
import { pushToast, toastError } from '@/composables/toast'
import { desktopApi, myDesktopApi, type DesktopAction, type DesktopConnection, type DesktopNetwork, type DesktopRow, type MyDesktop, type RuntimeView } from './api'
import { desktopAddress, networkAddress, withLogin, type DesktopAddress } from './utils/address'

const ACTION_TEXT: Record<DesktopAction, string> = { start: '启动', stop: '停止', restart: '重启' }

/** 正在提交的操作，避免重复点击；提交后的进度由实时状态显示 */
const submitting = reactive(new Set<number>())

export const isSubmitting = (id: number) => submitting.has(id)

export async function operate(row: Pick<DesktopRow, 'id' | 'name'>, action: DesktopAction, submit = desktopApi.operate) {
  if (submitting.has(row.id)) return
  if (action !== 'start') {
    const ok = await confirm({
      title: `${ACTION_TEXT[action]}桌面`,
      message: `确认${ACTION_TEXT[action]}「${row.name}」吗？桌面里正在运行的程序会被关闭，请先保存工作。`,
      confirmText: ACTION_TEXT[action],
      danger: action === 'stop',
    })
    if (!ok) return
  }
  submitting.add(row.id)
  try {
    await submit(row.id, action)
  } catch (error) {
    toastError(error, `${ACTION_TEXT[action]}失败`)
  } finally {
    submitting.delete(row.id)
  }
}

/** 批量操作：逐台提交，互不影响，最后汇总没有成功提交的 */
export async function operateAll(rows: DesktopRow[], action: DesktopAction) {
  if (!rows.length) return pushToast(`没有可以${ACTION_TEXT[action]}的桌面`, 'info')
  if (action !== 'start') {
    const ok = await confirm({
      title: `批量${ACTION_TEXT[action]}`,
      message: `确认${ACTION_TEXT[action]}选中的 ${rows.length} 台桌面吗？桌面里正在运行的程序会被关闭。`,
      confirmText: ACTION_TEXT[action],
      danger: action === 'stop',
    })
    if (!ok) return
  }
  const results = await Promise.allSettled(rows.map(row => desktopApi.operate(row.id, action)))
  const failed = rows.filter((_, i) => results[i].status === 'rejected').map(row => row.name)
  if (failed.length) pushToast(`${failed.join('、')} 没有${ACTION_TEXT[action]}，请单独重试`, 'danger')
  else pushToast(`已提交 ${rows.length} 台桌面的${ACTION_TEXT[action]}`)
}

const LOCAL_ONLY = '这台桌面目前只能在它所在的电脑上打开。请在编辑中把「谁可以打开」设为局域网，保存并重启桌面'
export const MY_LOCAL_ONLY = '这台桌面目前只能在它所在的电脑上打开，请联系管理员开放局域网访问'

export const openDesktop = (row: DesktopRow, runtime: RuntimeView | null) =>
  launch(runtime?.endpoint ? here(runtime.endpoint) : null, () => desktopApi.connection(row.id), LOCAL_ONLY)

export const openMyDesktop = (desktop: MyDesktop) =>
  launch(desktop.endpoint ? here(desktop.endpoint) : null, () => myDesktopApi.connection(desktop.id), MY_LOCAL_ONLY)

/** 从虚拟网络打开；这台设备有没有加入，网页无法判断，由使用的人确认 */
export const openOverNetwork = (id: number, network: DesktopNetwork, connect: (id: number) => Promise<DesktopConnection>) => {
  const address = { url: networkAddress(network), reachable: true }
  return launch(address, () => connect(id), '', () => address)
}

const here = (endpoint: DesktopConnection['endpoint']) => desktopAddress(endpoint, window.location.hostname)

/** 在新标签页打开桌面并自动登录；known 是已知的地址，localOnly 是当前设备打不开时的说明 */
async function launch(known: DesktopAddress | null, connect: () => Promise<DesktopConnection>, localOnly: string, resolve = (connection: DesktopConnection) => here(connection.endpoint)) {
  if (known && !known.reachable) return pushToast(localOnly, 'info')
  // 先同步打开空白页，等接口返回后再打开会被浏览器当成弹窗拦截
  const tab = window.open('about:blank', '_blank')
  if (!tab) return pushToast('浏览器拦截了新标签页，请允许本站弹出窗口', 'danger')
  // 桌面里的网页不应能控制管理后台所在的标签页
  tab.opener = null
  try {
    const connection = await connect()
    const address = resolve(connection)
    if (!address.reachable) {
      tab.close()
      return pushToast(localOnly, 'info')
    }
    tab.location.href = withLogin(address.url, connection.loginUser, connection.loginPassword)
  } catch (error) {
    tab.close()
    toastError(error, '打开桌面失败')
  }
}
