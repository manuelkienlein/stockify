import assert from 'node:assert/strict'
import test from 'node:test'
import { calculateAssetDividends } from '../app/features/research/utils/asset-dividends.ts'
import type { Transaction } from '../app/shared/domain/portfolio-data.ts'

function row(id: string, date: string, type: Transaction['type'], amount: number, assetId = 'aapl'): Transaction {
  return { id, date, type, amount, fee: 0, assetId, source: 'CSV' }
}

test('dividend months are based on observed asset bookings and exclude foreign assets and tax', () => {
  const results = calculateAssetDividends(
    'aapl',
    [
      row('1', '2025-12-01', 'buy', 100),
      row('5', '2026-03-16', 'sell', 120),
      row('2', '2026-01-19', 'dividend', 3),
      row('3', '2026-01-19', 'dividend', 2),
      row('4', '2026-01-19', 'tax', 1),
      row('6', '2026-04-04', 'dividend', 9, 'msft'),
    ],
    'month',
  )
  assert.deepEqual(
    results.periods.map((period) => [period.key, period.amount, period.cumulative]),
    [
      ['2025-12', 0, 0],
      ['2026-01', 5, 5],
      ['2026-02', 0, 5],
      ['2026-03', 0, 5],
    ],
  )
  assert.equal(results.total, 5)
  assert.equal(results.payments.length, 2)
})

test('a single payment renders a period, and missing payments stay empty', () => {
  const transactions = [row('1', '2025-09-10', 'dividend', 8)]
  assert.deepEqual(calculateAssetDividends('aapl', transactions, 'year').periods, [
    { key: '2025', amount: 8, cumulative: 8 },
  ])
  assert.deepEqual(calculateAssetDividends('msft', transactions, 'year'), { periods: [], payments: [], total: 0 })
})

test('dividends use booked units and only their own tax or refund even on the same day', () => {
  const date = '2026-03-16'
  const { payments, total } = calculateAssetDividends(
    'aapl',
    [
      { ...row('a', date, 'dividend', 10), reference: 'tr:1:a', fee: 0.5 },
      { ...row('b', date, 'dividend', 4), reference: 'tr:1:b' },
      { ...row('c', date, 'tax', 2), reference: 'tr:1:a:tax' },
      { ...row('d', date, 'taxRefund', 0.25), reference: 'tr:1:b:tax' },
      { ...row('e', date, 'tax', 1), reference: 'tr:1:sale:tax' },
      { ...row('f', date, 'tax', 3, 'msft'), reference: 'tr:1:a:tax' },
    ],
    'month',
    { a: '2.5', b: '4' },
  )
  assert.equal(total, 14)
  assert.deepEqual(
    payments.map((p) => [p.id, p.bookedQuantity, p.grossPerShare, p.tax, p.net]),
    [
      ['b', 4, 1, 0.25, 4.25],
      ['a', 2.5, 4, -2, 7.5],
    ],
  )
})

test('missing history and closed positions have no per-share figure and unlinked taxes stay separate', () => {
  const date = '2026-03-16'
  const { payments } = calculateAssetDividends(
    'aapl',
    [
      row('a', date, 'dividend', 10),
      { ...row('b', date, 'dividend', 4), reference: 'tr:1:b' },
      row('c', date, 'tax', 2),
      { ...row('d', '2026-03-17', 'tax', 1), reference: 'tr:1:b:tax' },
    ],
    'year',
    { b: '0' },
  )
  assert.deepEqual(
    payments.map((p) => [p.id, p.bookedQuantity, p.grossPerShare, p.tax, p.net]),
    [
      ['b', 0, null, null, 4],
      ['a', null, null, null, 10],
    ],
  )
})
