import test from 'node:test'
import assert from 'node:assert/strict'
import { addDays, addMonths, formatDate, monthGrid, parseDate, rangePresets, weekdayOf } from '../date.ts'

test('parseDate accepts only real dates in YYYY-MM-DD form', () => {
  assert.equal(formatDate(parseDate('2024-02-29')!), '2024-02-29')
  for (const text of ['2026-02-29', '2026-13-01', '2026-2-1', '2026-02-01 08:00:00', '', null, undefined]) assert.equal(parseDate(text), null)
})

test('day and month steps cross month and year boundaries', () => {
  assert.equal(addDays('2026-12-31', 1), '2027-01-01')
  assert.equal(addDays('2024-03-01', -1), '2024-02-29')
  assert.equal(addMonths('2026-01-31', 1), '2026-02-28')
  assert.equal(addMonths('2024-02-29', 12), '2025-02-28')
  assert.equal(addMonths('2026-01-15', -1), '2025-12-15')
})

test('month grid always has six Monday-first weeks and contains the whole month', () => {
  for (const [day, first] of [['2026-12-24', '2026-11-30'], ['2027-02-10', '2027-02-01'], ['2026-03-31', '2026-02-23']]) {
    const days = monthGrid(day)
    assert.equal(days.length, 42)
    assert.equal(days[0], first)
    assert.equal(weekdayOf(days[0]), 0)
    assert.equal(new Set(days).size, 42)
    assert.ok(days.includes(day))
  }
})

test('range presets include today and compare as plain text', () => {
  assert.deepEqual(rangePresets('2026-03-05').map(p => [p.label, p.start, p.end]), [
    ['今天', '2026-03-05', '2026-03-05'],
    ['近 7 天', '2026-02-27', '2026-03-05'],
    ['近 30 天', '2026-02-04', '2026-03-05'],
    ['本月', '2026-03-01', '2026-03-05'],
  ])
})
