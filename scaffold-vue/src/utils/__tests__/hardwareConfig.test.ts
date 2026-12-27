import test from 'node:test'
import assert from 'node:assert/strict'
import { hardwareId, hardwareJson, isHardwareConfig } from '../hardwareConfig.ts'

const basic = {
  cpuModel: 'Example CPU', cpuCores: 12, threadsPerCore: 2,
  diskModel: 'Example SSD', diskSizeGb: 512, boardVendor: '示例厂商', boardName: 'Test Board',
}

test('hardware import accepts an ID or a full parameter key, never an unrelated key', () => {
  assert.equal(hardwareId('  Office_1-A '), 'office_1-a')
  assert.equal(hardwareId('Desktop.Hardware.OFFICE'), 'office')
  assert.equal(hardwareId('a'.repeat(64)), 'a'.repeat(64))
  for (const bad of ['', '.', '-a', 'a b', 'a'.repeat(65), 'desktop.hardware.', 'sys.other.setting']) {
    assert.equal(hardwareId(bad), '')
  }
  assert.equal(isHardwareConfig('desktop.hardware.office'), true)
  assert.equal(isHardwareConfig('desktop.hardwareEnabled'), false)
})

test('hardware import accepts the collector output, formats it for editing and saves compact JSON', () => {
  const full = {
    ...basic, logicalProcessors: 20, memoryMb: 32768, boardSerial: 'B-1', diskSerial: '',
    monitors: ['Display'], networkAdapters: ['Ethernet'], gpuModels: ['GPU A', 'GPU B'],
  }
  const pretty = hardwareJson('\uFEFF' + JSON.stringify(full), true)
  assert.equal(pretty, JSON.stringify(full, null, 2))
  assert.equal(hardwareJson(pretty), JSON.stringify(full))
  assert.deepEqual(JSON.parse(hardwareJson(JSON.stringify(basic))), basic)
})

test('hardware import rejects invalid JSON, missing fields, invalid counts and unsafe values', () => {
  for (const text of ['broken', 'null', '[]', '{}', '{"cpuModel":1}']) assert.throws(() => hardwareJson(text))
  for (const invalid of [
    { cpuCores: 1.2 }, { cpuCores: 257 }, { threadsPerCore: 3 }, { diskSizeGb: 0 }, { diskSizeGb: '512' },
    { logicalProcessors: 11 }, { logicalProcessors: 25 }, { memoryMb: -1 }, { diskSerial: 'a\nb' },
    { boardName: ' ' }, { monitors: [null] }, { networkAdapters: 'x' }, { gpuModels: ['x'.repeat(129)] },
    { networkAdapters: Array(17).fill('x') }, { extra: 'unrelated' },
  ]) assert.throws(() => hardwareJson(JSON.stringify({ ...basic, ...invalid })))
})

test('hardware import enforces the saved length on compact JSON', () => {
  const escaped = Array(16).fill('"'.repeat(128))
  assert.throws(() => hardwareJson(JSON.stringify({ ...basic, monitors: escaped, gpuModels: escaped })), /8192/)
})
