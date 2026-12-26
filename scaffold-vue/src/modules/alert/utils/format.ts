import type { AlertChannel, AlertKind, AlertRow } from '../api.ts'

export const KINDS: Record<AlertKind, string> = {
  desktop: '桌面异常',
  offline: '桌面无法上网',
  entry: '桌面网页打不开',
  disk: '磁盘空间不足',
  engine: 'Docker 连不上',
  cache: 'Redis 连不上',
  database: '数据库连不上',
}

export interface ChannelMeta {
  label: string
  /** 推送地址的样子，用作输入框提示 */
  sample: string
  /** 在哪里取得地址 */
  hint: string
  /** 是否支持签名密钥 */
  signed?: boolean
}

export const CHANNELS: Record<Exclude<AlertChannel, 'none'>, ChannelMeta> = {
  wecom: { label: '企业微信', sample: 'https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=…', hint: '在群设置里添加「消息推送」机器人后，复制它的地址。' },
  dingtalk: { label: '钉钉', sample: 'https://oapi.dingtalk.com/robot/send?access_token=…', hint: '在群设置里添加「自定义」机器人。安全设置选「加签」时把密钥填在下面，选「自定义关键词」时填「告警」。', signed: true },
  feishu: { label: '飞书', sample: 'https://open.feishu.cn/open-apis/bot/v2/hook/…', hint: '在群设置里添加「自定义机器人」。启用了签名校验时，把密钥填在下面。', signed: true },
  webhook: { label: '自定义地址', sample: 'https://example.com/hook', hint: '告警以 JSON 发送：text 是文字内容，alerts 是每条告警的详细信息。' },
}

/** 持续时长，与通知里的写法一致 */
export function formatLasted(seconds: number) {
  const minutes = Math.max(1, Math.floor(seconds / 60))
  if (minutes < 60) return `${minutes} 分钟`
  if (minutes < 1440) return minutes % 60 ? `${Math.floor(minutes / 60)} 小时 ${minutes % 60} 分钟` : `${minutes / 60} 小时`
  const hours = Math.floor(minutes % 1440 / 60)
  return hours ? `${Math.floor(minutes / 1440)} 天 ${hours} 小时` : `${Math.floor(minutes / 1440)} 天`
}

/** 最近一次通知（发生或恢复）的结果 */
export function noticeText(row: Pick<AlertRow, 'noticeState' | 'resolvedAt'>) {
  switch (row.noticeState) {
    case 'sent': return row.resolvedAt ? '恢复已通知' : '已通知'
    case 'pending': return '等待发送'
    case 'failed': return '没有送达'
    default: return '未设置推送'
  }
}

/** 两次查询之间新出现的告警；第一次查询时已有的不算，避免一打开页面就弹提示 */
export function newAlerts<T extends { id: number }>(before: T[] | null, now: T[]): T[] {
  if (!before) return []
  const newest = Math.max(0, ...before.map(item => item.id))
  return now.filter(item => item.id > newest)
}
