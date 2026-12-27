import test from 'node:test'
import assert from 'node:assert/strict'
import { DEVICE_ID, networkSummary, SUBNET } from '../utils/format.ts'

test('network summary leaves out what is not there', () => {
  assert.equal(networkSummary({ desktops: 2, devices: 3 }), '2 台桌面 · 3 台设备')
  assert.equal(networkSummary({ desktops: 0, devices: 1 }), '1 台设备')
  assert.equal(networkSummary({ desktops: 0, devices: 0 }), '还没有设备')
})

test('subnets and device ids are checked before they are sent', () => {
  for (const good of ['10.10.20.0/24', '192.168.0.0/16', '10.0.0.16/28']) assert.ok(SUBNET.test(good), good)
  for (const bad of ['10.10.20.0', '10.0.0.0/8', '10.0.0.0/30', '10.10.20/24', 'fd00::/64']) assert.ok(!SUBNET.test(bad), bad)
  assert.ok(DEVICE_ID.test('a1B2c3d4e5'))
  // 网络 ID 是 16 位，容易填错
  assert.ok(!DEVICE_ID.test('8056c2e21c000001'))
})
