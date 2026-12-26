import test from 'node:test'
import assert from 'node:assert/strict'
import { fileProblem, formatSize } from '../file.ts'
import { nextSort } from '../sort.ts'

test('formatSize picks a readable unit', () => {
  assert.deepEqual([0, 1023, 1536, 250 * 1024, 5 * 1024 ** 2, 3 * 1024 ** 3].map(formatSize), ['0 B', '1023 B', '1.5 KB', '250 KB', '5 MB', '3 GB'])
})

test('fileProblem checks extension, emptiness and size', () => {
  const rule = { accept: '.xlsx, .PDF', maxSizeMb: 1 }
  assert.equal(fileProblem({ name: '用户.XLSX', size: 10 }, rule), undefined)
  assert.equal(fileProblem({ name: 'a.pdf', size: 1024 * 1024 }, rule), undefined)
  assert.equal(fileProblem({ name: 'a.xls', size: 10 }, rule), '只能上传 .xlsx、.pdf 文件')
  assert.equal(fileProblem({ name: 'a.pdf', size: 0 }, rule), '文件内容为空')
  assert.equal(fileProblem({ name: 'a.pdf', size: 1024 * 1024 + 1 }, rule), '文件超过 1 MB')
  assert.equal(fileProblem({ name: 'anything', size: 1 }, {}), undefined)
})

test('nextSort cycles ascending, descending, default', () => {
  const asc = nextSort(null, 'name')
  assert.deepEqual(asc, { field: 'name', order: 'asc' })
  const desc = nextSort(asc, 'name')
  assert.deepEqual(desc, { field: 'name', order: 'desc' })
  assert.equal(nextSort(desc, 'name'), null)
  assert.deepEqual(nextSort(desc, 'size'), { field: 'size', order: 'asc' })
})
