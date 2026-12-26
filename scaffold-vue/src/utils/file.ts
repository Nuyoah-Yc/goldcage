/* 文件相关纯函数 */

export function formatSize(bytes: number) {
  if (bytes < 1024) return `${bytes} B`
  const kb = bytes / 1024
  if (kb < 1024) return `${trim(kb)} KB`
  const mb = kb / 1024
  return mb < 1024 ? `${trim(mb)} MB` : `${trim(mb / 1024)} GB`
}

const trim = (value: number) => (value >= 100 ? Math.round(value) : Math.round(value * 10) / 10)

export interface FileRule {
  /** 允许的扩展名，逗号分隔，与 input 的 accept 写法一致：.pdf,.docx */
  accept?: string
  maxSizeMb?: number
}

/** 上传前检查，返回不符合的原因；最终以后端校验为准 */
export function fileProblem(file: { name: string; size: number }, rule: FileRule): string | undefined {
  const allowed = (rule.accept ?? '').split(',').map(s => s.trim().toLowerCase()).filter(Boolean)
  if (allowed.length && !allowed.some(ext => file.name.toLowerCase().endsWith(ext))) return `只能上传 ${allowed.join('、')} 文件`
  if (file.size === 0) return '文件内容为空'
  if (rule.maxSizeMb && file.size > rule.maxSizeMb * 1024 * 1024) return `文件超过 ${rule.maxSizeMb} MB`
  return undefined
}
