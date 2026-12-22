import assert from 'node:assert/strict'
import test from 'node:test'
import {
  catalogRows,
  selectedKeys,
  selection,
  instrumentKey,
  subscriptionKeys,
  updateSubscription,
} from '../app/features/catalog/utils/market-selection.ts'
import type { CatalogSelection } from '../app/shared/api/generated/stockify'

const amazon = { id: 1, name: 'Amazon', key: 'US0231351067', kind: 'STOCK', symbol: 'AMZN', currency: 'USD' }
const coin = { id: 2, name: 'Bitcoin', key: 'crypto:BTC', kind: 'CRYPTO', symbol: 'BTC', currency: 'USD' }
const data: CatalogSelection = {
  catalog: {
    instruments: [amazon, coin, { ...amazon, id: 3, name: 'Apple', key: 'US0378331005', currency: '' }],
    pairs: [
      { pair: 'EUR/USD', rate: '1.20', date: '2026-01-02', source: 'ECB' },
      { pair: 'EUR/CHF', rate: '', date: '', source: 'ECB' },
      { pair: 'USD/GBP', rate: '0.8', date: '2026-01-02', source: 'MANUAL' },
    ],
    currencies: [{ code: 'EUR', name: 'Euro', fxEnabled: false }],
  },
  pending: [amazon.key],
  local: [coin.key],
  management: false,
  subscription: selection('ALL', []),
}
const rows = catalogRows(data, [{ isin: '', category: 'Krypto', symbol: 'btc' }])
const allRows = Object.values(rows).flat()

test('Market Data marks exact broker and portfolio matches and skips missing denominations', () => {
  assert.deepEqual(
    rows.instruments.filter((row) => row.pending).map((row) => row.key),
    [amazon.key],
  )
  assert.deepEqual(
    rows.instruments.filter((row) => row.portfolio && row.local).map((row) => row.key),
    [coin.key],
  )
  assert.deepEqual(selection('ALL', allRows), {
    dataset: 'ALL',
    all: false,
    instruments: [amazon.key, coin.key],
    currencies: ['EUR'],
    pairs: ['EUR/USD', 'EUR/CHF'],
  })
})
test('Specialized requests exclude incompatible checkboxes across tabs', () => {
  assert.deepEqual([...selectedKeys(selection('FX', allRows))], ['EUR/USD', 'EUR/CHF'])
  assert.deepEqual([...selectedKeys(selection('CATALOG', allRows))], [amazon.key, coin.key, 'EUR'])
  assert.deepEqual([...selectedKeys(selection('PRICES', allRows))], [amazon.key, coin.key])
  for (const dataset of ['SPLITS', 'REPORTS'] as const) {
    assert.deepEqual([...selectedKeys(selection(dataset, allRows))], [amazon.key])
  }
})
test('Empty selection pauses and only explicit all includes future entries', () => {
  assert.equal(selection('ALL', []).all, false)
  assert.deepEqual(selection('FX', allRows, true), {
    dataset: 'FX',
    all: true,
    currencies: [],
    pairs: [],
    instruments: [],
  })
})

test('Cloud toggles share ISIN or crypto keys between catalogs and keep all other categories', () => {
  assert.equal(instrumentKey({ ...amazon, isin: amazon.key }), amazon.key)
  assert.equal(instrumentKey({ ...coin, isin: null, symbol: 'btc' }), coin.key)
  assert.equal(instrumentKey({ ...amazon, isin: null }), '')
  const existing = selection('ALL', [...rows.pairs, ...rows.currencies, rows.instruments[1]!])
  const next = updateSubscription(existing, allRows, rows.instruments, true)
  assert.deepEqual(next.instruments, [amazon.key, coin.key])
  assert.deepEqual(next.currencies, ['EUR'])
  assert.deepEqual(next.pairs, ['EUR/CHF', 'EUR/USD'])
  assert.deepEqual(existing.instruments, [coin.key])
  assert.deepEqual(updateSubscription(next, allRows, [rows.instruments[0]!], false).instruments, [coin.key])
  assert.deepEqual(updateSubscription(next, allRows, 'all', false), selection('ALL', []))
})

test('All subscriptions cover available rows and switching one off preserves the others', () => {
  const all = updateSubscription(data.subscription, allRows, 'all', true)
  assert.equal(all.all, true)
  assert.deepEqual(subscriptionKeys(all, allRows), new Set([amazon.key, coin.key, 'EUR', 'EUR/USD', 'EUR/CHF']))
  const withoutCoin = updateSubscription(all, allRows, [rows.instruments[1]!], false)
  assert.equal(withoutCoin.all, false)
  assert.deepEqual(subscriptionKeys(withoutCoin, allRows), new Set([amazon.key, 'EUR', 'EUR/USD', 'EUR/CHF']))
  const prices = selection('PRICES', [], true)
  assert.deepEqual(subscriptionKeys(prices, allRows), new Set([amazon.key, coin.key]))
  assert.deepEqual(
    updateSubscription(prices, allRows, [rows.instruments[0]!], false),
    selection('PRICES', [rows.instruments[1]!]),
  )
  assert.deepEqual(
    updateSubscription(prices, allRows, [rows.pairs[0]!], true),
    selection('ALL', [...rows.instruments, rows.pairs[0]!]),
  )
})
