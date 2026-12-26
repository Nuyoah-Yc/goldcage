/* 日期纯函数：统一使用本地时区的 YYYY-MM-DD 文本，与后端的日期参数一致，同时可以直接按字符串比较先后 */

export function formatDate(date: Date) {
  const pad = (n: number, length = 2) => String(n).padStart(length, '0')
  return `${pad(date.getFullYear(), 4)}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

/** 解析 YYYY-MM-DD；格式不对或日期不存在（如 2 月 30 日）返回 null */
export function parseDate(text?: string | null): Date | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text ?? '')
  if (!match) return null
  const date = new Date(Number(match[1]), Number(match[2]) - 1, Number(match[3]))
  return formatDate(date) === text ? date : null
}

export const today = () => formatDate(new Date())

export function addDays(text: string, days: number) {
  const date = parseDate(text) ?? new Date()
  date.setDate(date.getDate() + days)
  return formatDate(date)
}

/** 加减月份；目标月没有这一天时取该月最后一天（1 月 31 日加一个月是 2 月 28 日） */
export function addMonths(text: string, months: number) {
  const date = parseDate(text) ?? new Date()
  const lastDay = new Date(date.getFullYear(), date.getMonth() + months + 1, 0).getDate()
  return formatDate(new Date(date.getFullYear(), date.getMonth() + months, Math.min(date.getDate(), lastDay)))
}

/** 星期几：0 周一 … 6 周日 */
export const weekdayOf = (text: string) => ((parseDate(text) ?? new Date()).getDay() + 6) % 7

/** 某日所在月的日历：固定 6 行 42 天，周一开头，含前后月补位 */
export function monthGrid(text: string) {
  const first = `${text.slice(0, 7)}-01`
  const start = addDays(first, -weekdayOf(first))
  return Array.from({ length: 42 }, (_, i) => addDays(start, i))
}

export interface DatePreset { label: string; start: string; end: string }

/** 常用日期范围，「近 N 天」包含今天 */
export function rangePresets(base = today()): DatePreset[] {
  return [
    { label: '今天', start: base, end: base },
    { label: '近 7 天', start: addDays(base, -6), end: base },
    { label: '近 30 天', start: addDays(base, -29), end: base },
    { label: '本月', start: `${base.slice(0, 7)}-01`, end: base },
  ]
}
