import test from 'node:test'
import assert from 'node:assert/strict'
import { CHANNELS, formatLasted, KINDS, newAlerts, noticeText } from '../utils/format.ts'

test('durations match the wording used in notifications', () => {
  assert.equal(formatLasted(5), '1 分钟')
  assert.equal(formatLasted(59 * 60), '59 分钟')
  assert.equal(formatLasted(2 * 3600), '2 小时')
  assert.equal(formatLasted(2 * 3600 + 300), '2 小时 5 分钟')
  assert.equal(formatLasted(24 * 3600), '1 天')
  assert.equal(formatLasted(75 * 3600), '3 天 3 小时')
})

test('only alerts that appear while the page is open pop up', () => {
  assert.deepEqual(newAlerts(null, [{ id: 3 }]), [])
  assert.deepEqual(newAlerts([], [{ id: 3 }]), [{ id: 3 }])
  // 恢复后列表里补进来的旧告警不是新的
  assert.deepEqual(newAlerts([{ id: 9 }, { id: 5 }], [{ id: 9 }, { id: 4 }]), [])
  assert.deepEqual(newAlerts([{ id: 9 }], [{ id: 11 }, { id: 9 }]), [{ id: 11 }])
})

test('notice result says whether the latest message arrived', () => {
  assert.equal(noticeText({ noticeState: 'sent', resolvedAt: null }), '已通知')
  assert.equal(noticeText({ noticeState: 'sent', resolvedAt: '2026-12-26 20:00' }), '恢复已通知')
  assert.equal(noticeText({ noticeState: 'none', resolvedAt: null }), '未设置推送')
})

test('every kind and channel has a label', () => {
  assert.equal(Object.keys(KINDS).length, 7)
  assert.deepEqual(Object.values(CHANNELS).filter(item => item.signed).map(item => item.label), ['钉钉', '飞书'])
})
