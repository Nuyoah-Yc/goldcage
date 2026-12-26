import test from 'node:test'
import assert from 'node:assert/strict'
import { fetchAllPages } from '../pages.ts'

test('fetchAllPages reads every page up to total', async () => {
  const source = Array.from({ length: 230 }, (_, i) => i + 1)
  const calls: unknown[] = []
  const rows = await fetchAllPages(async query => {
    calls.push(query)
    const pageNum = Number(query.pageNum)
    const pageSize = Number(query.pageSize)
    return { pageNum, pageSize, total: source.length, rows: source.slice((pageNum - 1) * pageSize, pageNum * pageSize) }
  })

  assert.deepEqual(rows, source)
  assert.deepEqual(calls, [1, 2, 3].map(pageNum => ({ pageNum, pageSize: 100 })))
})

test('fetchAllPages stops when a page is empty even if total is larger', async () => {
  let calls = 0
  const rows = await fetchAllPages(async () => {
    calls += 1
    return { pageNum: calls, pageSize: 100, total: 5, rows: calls === 1 ? ['a'] : [] }
  })

  assert.deepEqual(rows, ['a'])
  assert.equal(calls, 2)
})
