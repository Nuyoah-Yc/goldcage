import test from 'node:test'
import assert from 'node:assert/strict'
import { createHttpClient } from '../http.ts'
import { createFilesApi } from '../files.ts'
import { createSystemApi } from '../system.ts'

function recorder() {
  const calls: Array<{ request: string; init: RequestInit }> = []
  const fetcher = async (url: string | URL | Request, init?: RequestInit) => {
    calls.push({ request: `${init?.method ?? 'GET'} ${url}`, init: init ?? {} })
    return new Response(JSON.stringify({ code: 200, message: 'success', data: { id: 1 } }), { status: 200 })
  }
  return { calls, client: createHttpClient({ baseUrl: 'https://api.test/v1', tokenProvider: () => 'token', fetcher }) }
}

test('upload sends the file as form data and lets the browser set the content type', async () => {
  const { calls, client } = recorder()
  const file = new File(['内容'], '合同.pdf')

  await createFilesApi(client).upload(file)
  await createSystemApi(client).users.import(file)

  assert.deepEqual(calls.map(c => c.request), ['POST https://api.test/v1/files', 'POST https://api.test/v1/system/users/import'])
  for (const { init } of calls) {
    assert.ok(init.body instanceof FormData)
    assert.equal((init.body.get('file') as File).name, '合同.pdf')
    const headers = init.headers as Record<string, string>
    assert.equal(headers.Authorization, 'Bearer token')
    assert.equal(headers['Content-Type'], undefined)
  }
})

test('download resolves the stored url against the configured api address', async () => {
  const { calls, client } = recorder()
  const api = createFilesApi(client)

  const blob = await api.download('/api/files/0a1b.pdf')
  await api.remove(7)

  assert.ok(blob.size > 0)
  assert.deepEqual(calls.map(c => c.request), ['GET https://api.test/v1/files/0a1b.pdf', 'DELETE https://api.test/v1/files/7'])
})
