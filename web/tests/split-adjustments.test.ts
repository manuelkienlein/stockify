import assert from 'node:assert/strict'
import test from 'node:test'
import { tradesInCurrentUnits, withBrokerSplits } from '../app/features/research/utils/splits.ts'
import { buildHoldingHistory } from '../app/features/portfolio/utils/investment-performance.ts'
import { buildQuantityTimeline } from '../app/features/research/utils/asset-holdings.ts'
import type { Transaction } from '../app/shared/domain/portfolio-data'

const buy: Transaction = {
  id: 'buy',
  type: 'buy',
  assetId: 'test',
  quantity: 10,
  price: 100,
  source: 'CSV',
  date: '2025-01-02',
  amount: 1000,
  fee: 0,
}
const broker: Transaction = {
  ...buy,
  id: 'split',
  type: 'split',
  amount: 0,
  date: '2025-01-03',
  timestamp: '2025-01-03T08:00:00Z',
}
const sale: Transaction = {
  ...buy,
  id: 'sale',
  type: 'sell',
  quantity: 12,
  amount: 600,
  price: 50,
  date: broker.date,
  timestamp: '2025-01-03T11:00:00Z',
}
const event = { date: broker.date, beforeUnits: '10', afterUnits: '20', transactionId: 'split', inCatalog: false }
const raw = {
  currency: 'EUR',
  source: 'example',
  points: [
    { date: buy.date, open: 98, close: 100, low: 96, high: 102, volume: 240, splitFactor: 1 },
    { date: sale.date, open: 49, close: 50, low: 48, high: 51, volume: 100, splitFactor: 1 },
  ],
}

test('TR-only split adjusts the private chart, then catalog sync replaces the adjustment exactly once', () => {
  const personal = withBrokerSplits(raw, [event])!
  assert.equal(raw.points[0]?.close, 100)
  assert.deepEqual(personal.points[0], {
    date: buy.date,
    open: 49,
    low: 48,
    high: 51,
    close: 50,
    volume: 240,
    splitFactor: 0.5,
  })
  assert.equal(personal.points[1]?.close, 50)
  const known = { ...event, inCatalog: true }
  assert.equal(withBrokerSplits(personal, [known]), personal)
  for (const [rows, actions] of [
    [[sale, broker, buy], [event]],
    [[sale, buy], [{ ...known, transactionId: null }]],
    [[sale, broker, buy], [known]],
  ] as const) {
    const current = tradesInCurrentUnits([...rows], actions)
    assert.deepEqual(
      buildHoldingHistory('test', current, personal.points).map((p) => p.quantity),
      [20, 8],
    )
    assert.deepEqual(
      buildQuantityTimeline(current, sale.date).map((p) => p.quantity),
      [20, 8],
    )
  }
  assert.equal(buy.quantity, 10)
})

test('prior buys and later sales are converted only by subsequent splits', () => {
  const reverse = { date: '2025-01-06', beforeUnits: '8', afterUnits: '2', transactionId: null, inCatalog: true }
  const trades = tradesInCurrentUnits([buy, broker, sale], [event, reverse])
  assert.deepEqual(
    trades.map((t) => t.quantity),
    [5, 3],
  )
  assert.equal(buildQuantityTimeline(trades, reverse.date).at(-1)?.quantity, 2)
})
