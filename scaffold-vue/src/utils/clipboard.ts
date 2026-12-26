export async function copyText(text: string) {
  // 浏览器只在 HTTPS 和本机地址下提供剪贴板接口；用局域网 IP 打开时改用旧的复制命令
  if (!navigator.clipboard?.writeText) return copyBySelection(text)
  try {
    await navigator.clipboard.writeText(text)
    return true
  } catch {
    return false
  }
}

function copyBySelection(text: string) {
  if (typeof document === 'undefined' || !document.execCommand) return false
  const focused = document.activeElement as HTMLElement | null
  const area = document.createElement('textarea')
  area.value = text
  area.setAttribute('readonly', '')
  area.style.cssText = 'position:fixed;top:0;left:0;opacity:0'
  document.body.appendChild(area)
  area.select()
  try {
    return document.execCommand('copy')
  } catch {
    return false
  } finally {
    area.remove()
    focused?.focus({ preventScroll: true })
  }
}
