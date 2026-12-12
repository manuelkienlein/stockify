import test from 'node:test'
import assert from 'node:assert/strict'
import { exchangeApi, uploadIssue } from '../app/features/catalog/api/exchange.ts'

test('market uploads accept non-empty CSV and ZIP files up to 512 MiB', () => {
  const file = (name: string, size: number) => ({ name, size }) as File
  assert.equal(uploadIssue(file('batch.CSV', 512 * 1024 * 1024)), '')
  assert.equal(uploadIssue(file('data.zip', 1)), '')
  assert.ok(uploadIssue(file('batch.txt', 10)))
  assert.ok(uploadIssue(file('data.zip', 0)))
  assert.ok(uploadIssue(file('data.zip', 512 * 1024 * 1024 + 1)))
})

test('market uploads send the original file to the selected preview or import route', async () => {
  const original = globalThis.$fetch
  const calls: {
    path: string
    options: { body: File; query: Record<string, boolean>; headers: Record<string, string> }
  }[] = []
  globalThis.$fetch = {
    create: () => (path: string, options: (typeof calls)[number]['options']) => {
      calls.push({ path, options })
    },
  } as unknown as typeof $fetch
  try {
    const api = exchangeApi('/backend')
    const csv = new File(['header'], 'quotes.CSV')
    const zip = new File(['data'], 'prices.zip')
    await api.importData(csv, true)
    await api.importData(csv, false)
    await api.importData(zip, true)
    await api.importData(zip, false)
    assert.deepEqual(
      calls.map((c) => [c.path, c.options.query]),
      [
        ['/api/v1/catalog/exchange/import/csv', { preview: true }],
        ['/api/v1/catalog/exchange/import/csv', { preview: false }],
        ['/api/v1/catalog/exchange/import/zip', { preview: true }],
        ['/api/v1/catalog/exchange/import/zip', { preview: false }],
      ],
    )
    assert.equal(calls[0]?.options.body, csv)
    assert.equal(calls[3]?.options.body, zip)
    assert.equal(calls[3]?.options.headers['Content-Type'], 'application/octet-stream')
  } finally {
    globalThis.$fetch = original
  }
})
