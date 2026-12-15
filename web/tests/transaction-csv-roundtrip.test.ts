import assert from 'node:assert/strict'
import test from 'node:test'
import type { Transaction } from '../app/shared/domain/portfolio-data.ts'
import { stockifyApi } from '../app/features/portfolio/api/stockify-api.ts'
import { exportTransactionCsv, parseTransactionCsv } from '../app/features/transactions/utils/transaction-csv.ts'

const ids = [
  '818fd56c-bd2f-4e8b-b1b5-9022c1884958',
  'f7a368e9-16f0-477c-bfa6-6b68019bcd85',
  '45896189-058f-42ca-9e97-e7c2336aefef',
]
const date = '2026-03-01'
const timestamp = `${date}T10:00:00.123456Z`

test('a mixed backend export sends original booking IDs, order, references and decimal values', async () => {
  const originalFetch = globalThis.$fetch
  const entries = [
    {
      id: ids[0],
      type: 'DEPOSIT',
      source: 'TRADE_REPUBLIC',
      externalReference: 'tr:default:cash',
      amount: '100.000000000000000001',
    },
    { id: ids[1], type: 'TAX', source: 'TRADE_REPUBLIC', externalReference: 'tr:default:cash:tax', amount: '1.50' },
    { id: ids[2], type: 'DEPOSIT', source: 'MANUAL', amount: '10', note: '=Erste Zeile\nZweite Zeile' },
  ].map((row) => ({ ...row, date, timestamp, fee: '0' }))
  const submitted: unknown[] = []
  const portfolioPath = '/api/v1/portfolios/depot-test'
  globalThis.$fetch = {
    create: () => async (path: string, options?: { body?: unknown }) => {
      if (options?.body) {
        assert.equal(path, `${portfolioPath}/import-previews`)
        submitted.push(options.body)
        return { added: 0, duplicates: 3, conflicts: 0 }
      }
      if (path === `${portfolioPath}/transactions`) return { items: entries, total: entries.length }
      if (path.endsWith('/instruments')) return { items: [], total: 0 }
      return []
    },
  } as unknown as typeof $fetch

  try {
    const api = stockifyApi('http://localhost:8080', () => 'depot-test')
    const transactions = await api.transactions()
    const csv = exportTransactionCsv(transactions, [])
    assert.ok(csv.includes("'=Erste Zeile"))
    const restored = parseTransactionCsv(csv, [])
    assert.deepEqual(restored.issues, [])
    assert.deepEqual(
      restored.rows.map((row) => row.existingEntryId),
      ids,
    )
    assert.deepEqual(
      restored.rows.map((row) => row.exactAmounts.amount),
      entries.map((row) => row.amount),
    )
    assert.deepEqual(
      restored.rows.map((row) => row.timestamp),
      [timestamp, timestamp, timestamp],
    )
    assert.equal(restored.rows[2]?.note, entries[2]?.note)
    assert.deepEqual(await api.submitImport(restored, 'stockify-test.csv', true), {
      added: 0,
      duplicates: 3,
      conflicts: 0,
    })
    const body = submitted[0] as {
      source: string
      transactions: { existingEntryId?: string; externalReference?: string; amount: string }[]
    }
    assert.equal(body.source, 'CSV')
    assert.deepEqual(
      body.transactions.map((row) => [row.existingEntryId, row.externalReference, row.amount]),
      entries.map((row) => [row.id, row.externalReference, row.amount]),
    )
  } finally {
    globalThis.$fetch = originalFetch
  }
})

test('generic import keeps exact decimals, computes missing trade amounts and preserves row order', () => {
  const asset = { id: 'test-stock', isin: '', name: 'Fiktive Aktie', symbol: 'TEST' }
  const csv = [
    'Datum;Währung;Typ;Wertpapier;Stückzahl;Kurs;Betrag;Referenz',
    `${date};EUR;buy;TEST;0,01005;100;;trade-1`,
    `${date};EUR;deposit;;;;1,000000000000000001;deposit-1`,
    `${date};EUR;deposit;;;;1,000000000000000002;deposit-2`,
    `${date};EUR;deposit;;;;1,0000000000000000001;invalid-precision`,
  ].join('\n')
  const parsed = parseTransactionCsv(csv, [asset])
  assert.deepEqual(
    parsed.issues.map((issue) => issue.line),
    [5],
  )
  assert.deepEqual(
    parsed.rows.map((row) => row.reference),
    ['trade-1', 'deposit-1', 'deposit-2'],
  )
  assert.deepEqual(
    parsed.rows.map((row) => row.exactAmounts.amount),
    ['1.01', '1.000000000000000001', '1.000000000000000002'],
  )
  const restored = parseTransactionCsv(exportTransactionCsv(parsed.rows, [asset]), [asset])
  assert.deepEqual(
    restored.rows.map((row) => row.exactAmounts),
    parsed.rows.map((row) => row.exactAmounts),
  )
})

test('a local booking never exports a ledger ID, and protected references restore exactly', () => {
  const demo: Transaction = {
    id: ids[0]!,
    date,
    type: 'deposit',
    amount: 25,
    fee: 0,
    source: 'Manuell',
    reference: "'=custom",
  }
  const csv = exportTransactionCsv([demo], [])
  assert.ok(csv.includes("''=custom"))
  assert.ok(!csv.includes(demo.id))
  const restored = parseTransactionCsv(csv, [])
  assert.equal(restored.rows[0]?.existingEntryId, undefined)
  assert.equal(restored.rows[0]?.reference, demo.reference)
})

test('Stockify exports use English columns, decimal points and protect spreadsheet-like symbols', () => {
  const security = { id: 'a', name: 'Test', symbol: '=FORMULA()', isin: '' }
  const csv = exportTransactionCsv(
    [{ type: 'buy', assetId: 'a', date, amount: 12.34, quantity: 1, price: 12.34, fee: 0 }],
    [security],
  )
  assert.equal(
    csv.split('\r\n')[0],
    '\uFEFFdate,type,asset,quantity,price,amount,fee,currency,note,reference,timestamp,ledger_entry_id,instrument_id',
  )
  assert.ok(csv.includes('"12.34"'))
  assert.ok(csv.includes("'=FORMULA()"))
  const parsed = parseTransactionCsv(csv, [security])
  assert.deepEqual(parsed.issues, [])
  assert.equal(parsed.rows[0]?.assetId, security.id)
})
