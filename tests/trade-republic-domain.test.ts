import assert from 'node:assert/strict'
import test from 'node:test'
import { buildHoldingHistory } from '../app/features/portfolio/utils/investment-performance.ts'
import type { PricePoint, Transaction } from '../app/shared/domain/portfolio-data.ts'

const instrument = { id: 'imported' }

function booking(
  id: string,
  type: Transaction['type'],
  amount: number,
  overrides: Partial<Transaction> = {},
): Transaction {
  return { id, type, amount, fee: 0, date: '2026-03-16', source: 'CSV', ...overrides }
}

test('a same-day split respects sub-millisecond broker ordering in the holdings chart', () => {
  const rows = [
    booking('sell', 'sell', 300, { assetId: instrument.id, quantity: 5, timestamp: '2026-03-16T08:00:00.000400Z' }),
    booking('split', 'split', 0, { assetId: instrument.id, quantity: 5, timestamp: '2026-03-16T08:00:00.000300Z' }),
    booking('second', 'buy', 240, {
      assetId: instrument.id,
      quantity: 3,
      fee: 1,
      timestamp: '2026-03-16T08:00:00.000200Z',
    }),
    booking('first', 'buy', 200, {
      assetId: instrument.id,
      quantity: 2,
      fee: 1,
      timestamp: '2026-03-16T08:00:00.000100Z',
    }),
  ]
  const quote = { date: '2026-03-16', open: 20, close: 20, low: 20, high: 20, volume: 1 }
  assert.equal(buildHoldingHistory(instrument.id, rows, [quote])[0]?.quantity, 5)
})

test('reversals reduce share quantity and missing or impossible split bookings never create positions', () => {
  const rows = [
    booking('missing', 'split', 0, { assetId: instrument.id, quantity: 5, date: '2026-03-14' }),
    booking('buy', 'buy', 100, { assetId: instrument.id, quantity: 10, date: '2026-03-15' }),
    booking('reverse', 'split', 0, { assetId: instrument.id, quantity: -5 }),
    booking('impossible', 'split', 0, { assetId: instrument.id, quantity: -6, date: '2026-03-17' }),
  ]
  const date = '2026-03-17'
  const quote: PricePoint = { date, open: 20, close: 20, low: 20, high: 20, volume: 1 }
  assert.equal(buildHoldingHistory(instrument.id, rows, [quote])[0]?.quantity, 5)
})
