import {
  datasets,
  datasetGroups,
  allDatasets,
  toggleMatches,
  exportFormat,
  importTotals,
  fileSize,
} from '../app/features/catalog/utils/exchange.ts'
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

test('all exchange datasets are selectable once', () => {
  const groups = datasetGroups.flatMap((group) => group.parts)
  assert.deepEqual([...groups].sort(), Object.keys(datasets).sort())
  assert.deepEqual([...allDatasets].sort(), groups.sort())
  assert.equal(datasetGroups[0]?.parts[0], 'PRICES')
})

test('one click selects all datasets and switches to ZIP, single exports can still be zipped', () => {
  const all = toggleMatches(['PRICES'], allDatasets)
  assert.equal(all.length, 13)
  assert.deepEqual(all, allDatasets)
  assert.equal(exportFormat(all, false), 'zip')
  assert.deepEqual(toggleMatches(all, allDatasets), [])
  assert.equal(exportFormat(['REPORTS'], false), 'csv')
  assert.equal(exportFormat(['REPORTS'], true), 'zip')
})

test('partial groups and filtered search results toggle across pages without losing other checks', () => {
  const ids = Array.from({ length: 63 }, (_, i) => String(i))
  const selected = toggleMatches(['outside', '0', '30'], ids)
  assert.equal(selected.length, 64)
  assert.ok(selected.includes('62'))
  assert.deepEqual(toggleMatches(selected, ids), ['outside'])
  assert.deepEqual(toggleMatches(selected, []), selected)
  assert.deepEqual(toggleMatches(['PRICES', 'COUNTRIES'], ['PRICES', 'REPORTS']), ['PRICES', 'COUNTRIES', 'REPORTS'])
})

test('preview totals separate changed and skipped rows, including small files', () => {
  assert.deepEqual(
    importTotals([
      { added: 2, updated: 1, skipped: 9 },
      { added: 0, updated: 3, skipped: 5 },
    ]),
    { added: 2, updated: 4, skipped: 14 },
  )
  assert.deepEqual(importTotals([]), { added: 0, updated: 0, skipped: 0 })
  assert.equal(fileSize(250), '250 B')
  assert.equal(fileSize(1536), '1,5 KiB')
  assert.equal(fileSize(512 * 1024 * 1024), '512 MiB')
})
