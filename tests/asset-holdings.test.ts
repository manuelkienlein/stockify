import assert from 'node:assert/strict'
import test from 'node:test'
import { buildQuantityTimeline } from '../app/features/research/utils/asset-holdings.ts'
import type { Transaction } from '../app/shared/domain/portfolio-data.ts'

function trade(date: string, type: Transaction['type'], quantity: number, time = '12:00:00'): Transaction {
  return {
    id: `${date}-${time}`,
    assetId: 'example',
    date,
    timestamp: `${date}T${time}Z`,
    type,
    quantity,
    amount: 0,
    fee: 0,
    source: 'CSV',
  }
}

test('share history groups split and sale on the same day and carries the final quantity forward', () => {
  const rows = [
    trade('2026-03-10', 'sell', 3, '12:00:01'),
    trade('2026-03-10', 'split', 8),
    trade('2026-01-03', 'buy', 2),
  ]
  assert.deepEqual(buildQuantityTimeline(rows, '2026-05-01'), [
    { date: '2026-01-03', quantity: 2, change: 2 },
    { date: '2026-03-10', quantity: 7, change: 5 },
    { date: '2026-05-01', quantity: 7, change: 0 },
  ])
})

test('selected periods carry in existing holdings and ignore non-trades', () => {
  const rows = [trade('2026-01-03', 'buy', 5), trade('2026-04-04', 'dividend', 5), trade('2026-05-02', 'sell', 5)]
  assert.deepEqual(buildQuantityTimeline(rows, '2026-05-01', '2026-03-01'), [
    { date: '2026-03-01', quantity: 5, change: 0 },
    { date: '2026-05-01', quantity: 5, change: 0 },
  ])
  assert.deepEqual(
    buildQuantityTimeline(rows, '2026-06-01', '2026-05-01').map((point) => point.quantity),
    [5, 0, 0],
  )
  assert.deepEqual(buildQuantityTimeline([trade('2026-05-01', 'split', 5)], '2026-05-31'), [])
})
