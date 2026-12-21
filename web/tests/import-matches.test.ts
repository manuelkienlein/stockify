import assert from 'node:assert/strict'
import test from 'node:test'
import { importRows, visibleMatches } from '../app/features/catalog/utils/import-matches.ts'
import type { ImportMatch } from '../app/shared/api/generated/stockify'

const stock = { id: 'aapl', name: 'Apple Inc.', symbol: 'APC', isin: 'US0378331005', currency: 'EUR' }
const coin = { id: 'btc', name: 'Bitcoin', symbol: 'BTC', isin: '', currency: 'USD' }
const source = 'TRADE_REPUBLIC'
const apple: ImportMatch = {
  identifier: { name: 'Apple', brokerId: 'tr-us0378331005', isin: stock.isin, source },
  instrumentId: stock.id,
  confirmed: false,
}
const bitcoin: ImportMatch = {
  identifier: { name: 'Bitcoin', brokerId: 'tr-btc', source },
  instrumentId: coin.id,
  confirmed: false,
}
const missing: ImportMatch = {
  identifier: { name: 'Apple', brokerId: 'tr-de0000000000', isin: 'DE0000000000', source },
  confirmed: false,
}

test('bulk assignment only includes recognized targets inside the current search and status filter', () => {
  const confirmed = { ...bitcoin, confirmed: true, identifier: { ...bitcoin.identifier, source: 'CSV' } }
  const rows = importRows([apple, bitcoin, missing, confirmed], [stock, coin])
  assert.deepEqual(visibleMatches(rows, 'all', '').automatic, [apple, bitcoin])
  assert.deepEqual(visibleMatches(rows, 'all', ' apc ').automatic, [apple])
  assert.deepEqual(visibleMatches(rows, 'all', 'APPLE').automatic, [apple])
  assert.deepEqual(visibleMatches(rows, 'recognized', 'us037833').automatic, [apple])
  assert.deepEqual(visibleMatches(rows, 'recognized', 'tr-BTC').automatic, [bitcoin])
  assert.deepEqual(visibleMatches(rows, 'confirmed', '').automatic, [])
  assert.deepEqual(
    visibleMatches(rows, 'open', '').visible.map((row) => row.match),
    [missing],
  )
  assert.equal(visibleMatches(rows, 'all', 'trade republic').visible.length, 3)
})

test('no automatic name guesses, cross-ISIN choices or implicit resolution of ambiguous symbols', () => {
  const conflict = { ...apple, instrumentId: null }
  const ambiguous = { ...bitcoin, instrumentId: null }
  const rows = importRows([missing, conflict, ambiguous], [stock, coin, { ...coin, id: 'second' }])
  assert.deepEqual(visibleMatches(rows, 'all', '').automatic, [])
  assert.deepEqual(rows[0]!.choices, [])
  assert.deepEqual(
    rows[1]!.choices.map((choice) => choice.value),
    [stock.id],
  )
  assert.equal(rows[2]!.choices.filter((choice) => choice.label.includes('BTC')).length, 2)
  assert.equal(new Set(rows.map((row) => row.key)).size, 3)
})

test('a target that disappeared between requests is excluded from automatic assignment', () => {
  const rows = importRows([apple, bitcoin], [coin])
  assert.deepEqual(visibleMatches(rows, 'all', '').automatic, [bitcoin])
  assert.deepEqual(rows[0]!.choices, [])
})
