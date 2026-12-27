import test from 'node:test'
import assert from 'node:assert/strict'
import { createSseParser } from '../utils/sse.ts'
import { desktopAddress, networkAddress, withLogin } from '../utils/address.ts'
import { allowedActions, formatUptime, myActions, nodeOptions, proxyText, pushSample, readableLogs, sparkPath, STATUS, subscriptionFacts } from '../utils/format.ts'

test('sse parser joins chunks, skips heartbeats and keeps partial events', () => {
  const feed = createSseParser()
  assert.deepEqual(feed(':ping\n\nevent:snapshot\nda'), [])
  assert.deepEqual(feed('ta:{"a":1}\n\nevent: snapshot\ndata: {"b"'), [{ event: 'snapshot', data: '{"a":1}' }])
  assert.deepEqual(feed(':2}\r\n\r\n'), [{ event: 'snapshot', data: '{"b":2}' }])
  assert.deepEqual(feed('data:x\ndata:y\n\n'), [{ event: 'message', data: 'x\ny' }])
})

test('desktop address follows where the console is opened from', () => {
  const lan = { path: '/0123456789ab/', localPort: 5444, lanPort: 5443 }
  assert.deepEqual(desktopAddress(lan, 'localhost'), { url: 'http://127.0.0.1:5444/0123456789ab/', reachable: true })
  assert.deepEqual(desktopAddress(lan, '192.168.1.5'), { url: 'https://192.168.1.5:5443/0123456789ab/', reachable: true })
  // 仅本机的桌面，以及没有 HTTPS 端口的旧桌面，从其他设备打不开，不能给出一个会黑屏的 HTTP 地址
  const local = { ...lan, lanPort: null }
  assert.equal(desktopAddress(local, '127.0.0.1').reachable, true)
  assert.equal(desktopAddress(local, '192.168.1.5').reachable, false)
  // 还没有重建的旧桌面仍用自己的端口
  assert.equal(desktopAddress({ path: '/', localPort: 3000, lanPort: 3001 }, '192.168.1.5').url, 'https://192.168.1.5:3001/')
})

test('desktop address in the virtual network uses its own https port', () => {
  const url = networkAddress({ ip: '10.10.20.1', port: 3001, path: '/0123456789ab/' })
  assert.equal(url, 'https://10.10.20.1:3001/0123456789ab/')
  assert.equal(withLogin(url, 'desktop', 'secret'), 'https://desktop:secret@10.10.20.1:3001/0123456789ab/')
})

test('login is embedded in the address without breaking special characters', () => {
  assert.equal(withLogin('http://127.0.0.1:3100/', 'desktop', 'a~b_c.d-1'), 'http://desktop:a~b_c.d-1@127.0.0.1:3100/')
})

test('actions match the current status', () => {
  assert.deepEqual(allowedActions('running'), { open: true, start: false, stop: true, restart: true, remove: true, archive: true })
  assert.equal(allowedActions('starting').stop, true)
  assert.equal(allowedActions('starting').start, false)
  assert.equal(allowedActions('error').start, true)
  assert.equal(allowedActions('removing').remove, false)
  assert.equal(allowedActions('unknown').start, false)
  assert.equal(allowedActions('backing_up').stop, true)
  assert.deepEqual(allowedActions('restoring'), { open: false, start: false, stop: false, restart: false, remove: false, archive: false })
  assert.equal(allowedActions('unknown').archive, false)
  assert.equal(Object.keys(STATUS).length, 10)
})

test('people who only use a desktop cannot stop a backup', () => {
  assert.deepEqual(myActions('running'), { open: true, start: false, stop: true, restart: true })
  assert.deepEqual(myActions('backing_up'), { open: false, start: false, stop: false, restart: false })
  assert.equal(myActions('starting').stop, true)
  assert.equal(myActions('stopped').start, true)
})

test('nodes are listed from fastest to unreachable, automatic first', () => {
  const nodes = [
    { name: '断开', type: 'Vless', delayMs: null, tested: true },
    { name: '没测', type: 'Vless', delayMs: null, tested: false },
    { name: '慢', type: 'Trojan', delayMs: 300, tested: true },
    { name: '快', type: 'Hysteria2', delayMs: 40, tested: true },
  ]
  assert.deepEqual(nodeOptions(nodes, '').map(item => [item.value, item.hint]), [
    ['', undefined], ['快', 'Hysteria2 · 40 ms'], ['慢', 'Trojan · 300 ms'], ['没测', 'Vless · 未测速'], ['断开', 'Vless · 连不上'],
  ])
  // 选定的节点已经不在订阅里，或还没有读取节点时，也要看得到选的是哪个
  assert.deepEqual(nodeOptions(nodes, '旧的')[1], { label: '旧的', value: '旧的', hint: '不在订阅里' })
  assert.deepEqual(nodeOptions([], '旧的').map(item => [item.value, item.hint]), [['', undefined], ['旧的', undefined]])
})

test('subscription facts leave out what the provider does not tell', () => {
  const now = Date.parse('2026-12-26T00:00:00Z')
  const empty = { nodes: [], current: null, updatedAt: null, usedBytes: null, totalBytes: null, expiresAt: null, problem: null, untested: 0 }
  assert.deepEqual(subscriptionFacts(empty, now), [{ label: '节点', value: '0 个可用 / 共 0 个' }])

  const nodes = [{ name: 'a', type: 'Vless', delayMs: 40, tested: true }, { name: 'b', type: 'Vless', delayMs: null, tested: true }]
  const full = { ...empty, nodes, usedBytes: 1024 ** 3, totalBytes: 100 * 1024 ** 3, expiresAt: '2027-01-05T00:00:00Z', updatedAt: '2026-12-26T00:00:00Z' }
  const facts = Object.fromEntries(subscriptionFacts(full, now).map(item => [item.label, item.value]))
  assert.equal(facts['节点'], '1 个可用 / 共 2 个')
  assert.match(facts['流量'], /^已用 1(\.0+)? GB \/ 100(\.0+)? GB$/)
  assert.match(facts['到期'], /^2027-01-0\d（还有 10 天）$/)
  assert.match(facts['更新'], /^2026-12-2\d \d\d:\d\d$/)
  assert.match(subscriptionFacts({ ...full, expiresAt: '2026-12-25T00:00:00Z' }, now)[2].value, /已到期/)
})

test('how a desktop goes online fits in one line', () => {
  const row = { proxyType: 'socks5' as const, proxyHost: 'host.docker.internal', proxyPort: 7890, proxyNode: null }
  assert.equal(proxyText(row), 'host.docker.internal:7890')
  assert.equal(proxyText({ ...row, proxyType: 'direct' }), '直连')
  assert.equal(proxyText({ ...row, proxyType: 'subscription' }), '订阅 · 自动选择')
  assert.equal(proxyText({ ...row, proxyType: 'subscription', proxyNode: '香港 01' }), '订阅 · 香港 01')
})

test('uptime keeps two units', () => {
  const now = Date.parse('2026-12-25T12:00:00Z')
  assert.equal(formatUptime('2026-12-25T11:59:18Z', now), '42 秒')
  assert.equal(formatUptime('2026-12-25T11:18:00Z', now), '42 分钟')
  assert.equal(formatUptime('2026-12-25T08:48:00Z', now), '3 小时 12 分')
  assert.equal(formatUptime('2026-12-23T07:00:00Z', now), '2 天 5 小时')
  assert.equal(formatUptime(null, now), '')
})

test('logs lose engine timestamps and terminal colours', () => {
  // 时间换成运行环境的本地时区，分秒不受时区影响
  assert.match(readableLogs('2026-12-25T09:30:01.123456789Z \u001b[31mERROR\u001b[0m x\n[init] y'), /^\d\d:30:01  ERROR x\n\[init\] y$/)
  assert.equal(readableLogs('2026-12-25T09:30:01.5Z a').slice(0, 2), String(new Date('2026-12-25T09:30:01Z').getHours()).padStart(2, '0'))
})

test('sparkline keeps a fixed window aligned to the right', () => {
  let series: number[] = []
  for (let i = 0; i < 70; i += 1) series = pushSample(series, i)
  assert.equal(series.length, 60)
  assert.equal(series[0], 10)
  assert.equal(sparkPath([], 100).line, '')
  assert.equal(sparkPath([0, 50], 100, 3).line, 'M50.00,100.00 L100.00,50.00')
  assert.equal(sparkPath([500], 100, 3).line, 'M100.00,0.00')
})
