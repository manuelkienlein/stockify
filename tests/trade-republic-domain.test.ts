import assert from 'node:assert/strict'
import test from 'node:test'
import { calculateAnnualReport } from '../app/utils/annual-report.ts'
import { buildHoldingHistory, calculateInvestmentPerformance } from '../app/utils/investment-performance.ts'
import { calculateHistory, calculatePortfolio } from '../app/utils/portfolio-math.ts'
import { demoAssets } from '../app/utils/portfolio-data.ts'
import type { Asset, PricePoint, Transaction } from '../app/utils/portfolio-data.ts'

const instrument: Asset = { ...demoAssets[0]!, id: 'imported', category: 'Fonds', price: 65, priceSource: 'trade' }

function nearlyEqual(actual: number | null, expected: number) {
  assert.notEqual(actual, null)
  assert.ok(Math.abs(actual - expected) < 0.00001, `${actual} should equal ${expected}`)
}

function booking(id: string, type: Transaction['type'], amount: number, overrides: Partial<Transaction> = {}): Transaction {
  return { id, type, amount, fee: 0, date: '2026-03-16', source: 'CSV', ...overrides }
}

test('a same-day split respects sub-millisecond broker ordering and preserves each FIFO lot basis', () => {
  const rows = [
    booking('sell', 'sell', 300, { assetId: instrument.id, quantity: 5, timestamp: '2026-03-16T08:00:00.000400Z' }),
    booking('split', 'split', 0, { assetId: instrument.id, quantity: 5, timestamp: '2026-03-16T08:00:00.000300Z' }),
    booking('second', 'buy', 240, { assetId: instrument.id, quantity: 3, fee: 1, timestamp: '2026-03-16T08:00:00.000200Z' }),
    booking('first', 'buy', 200, { assetId: instrument.id, quantity: 2, fee: 1, timestamp: '2026-03-16T08:00:00.000100Z' }),
  ]
  const result = calculateInvestmentPerformance(rows, [instrument]).get(instrument.id)!
  const matchedCost = 201 + 241 / 6
  assert.equal(result.quantity, 5)
  nearlyEqual(result.openCost, 442 - matchedCost)
  nearlyEqual(result.realized, 300 - matchedCost)
  assert.deepEqual(result.unmatchedSplits, [])
})

test('reversals reduce share quantity and missing or impossible split bookings never create positions', () => {
  const rows = [
    booking('missing', 'split', 0, { assetId: instrument.id, quantity: 5, date: '2026-03-14' }),
    booking('buy', 'buy', 100, { assetId: instrument.id, quantity: 10, date: '2026-03-15' }),
    booking('reverse', 'split', 0, { assetId: instrument.id, quantity: -5 }),
    booking('impossible', 'split', 0, { assetId: instrument.id, quantity: -6, date: '2026-03-17' }),
  ]
  const result = calculateInvestmentPerformance(rows, [instrument]).get(instrument.id)!
  assert.equal(result.quantity, 5)
  assert.equal(result.openCost, 100)
  assert.deepEqual(result.unmatchedSplits, ['missing', 'impossible'])

  const date = '2026-03-17'
  const quote: PricePoint = { date, open: 20, close: 20, low: 20, high: 20, volume: 1 }
  assert.equal(buildHoldingHistory(instrument.id, rows, [quote])[0]?.quantity, 5)
})

test('interest and tax refunds affect cash and results without inflating external contributions', () => {
  const rows = [
    booking('deposit', 'deposit', 1000, { date: '2026-03-15' }),
    booking('buy', 'buy', 100, { assetId: instrument.id, quantity: 2, fee: 1 }),
    booking('sell', 'sell', 60, { assetId: instrument.id, quantity: 1, fee: 1, date: '2026-03-17' }),
    booking('interest', 'interest', 9),
    booking('tax', 'tax', 3, { assetId: instrument.id }),
    booking('refund', 'taxRefund', 2, { assetId: instrument.id }),
  ]
  const portfolio = calculatePortfolio(rows, undefined, [instrument])
  assert.equal(portfolio.invested, 1000)
  assert.equal(portfolio.cash, 966)
  assert.equal(portfolio.marketValue, 65)
  assert.equal(portfolio.totalProfit, 31)
  assert.equal(portfolio.interest, 9)
  assert.equal(portfolio.taxPaid, 3)
  assert.equal(portfolio.taxRefunds, 2)
  assert.equal(portfolio.taxes, 1)

  const incomeRows = rows.filter(row => row.type !== 'buy' && row.type !== 'sell')
  const report = calculateAnnualReport(2026, calculateHistory(incomeRows), incomeRows)
  assert.equal(report?.deposits, 1000)
  assert.equal(report?.profit, 8)
  assert.equal(report?.taxes, 1)
  assert.equal(report?.interest, 9)
})

test('fractional trades preserve imported crypto quantities below one hundred-millionth', () => {
  const amount = 0.0000000000001
  const rows = [
    booking('cash', 'deposit', 1),
    booking('small', 'buy', 1, { assetId: instrument.id, quantity: amount }),
  ]
  const portfolio = calculatePortfolio(rows, undefined, [{ ...instrument, category: 'Krypto', price: 10_000_000_000_000 }])
  assert.equal(portfolio.positions[0]?.quantity, amount)
  assert.equal(portfolio.positions[0]?.asset.category, 'Krypto')
  assert.equal(portfolio.totalValue, 1)
  assert.equal(portfolio.totalProfit, 0)
})

test('a later buy in an incomplete long-only CSV book remains a new holding', () => {
  const rows = [
    booking('unknown-sale', 'sell', 200, { assetId: instrument.id, quantity: 2, date: '2026-03-15' }),
    booking('new-buy', 'buy', 120, { assetId: instrument.id, quantity: 2 }),
  ]
  const performance = calculateInvestmentPerformance(rows, [instrument], true)
  const result = performance.get(instrument.id)!
  assert.equal(result.quantity, 2)
  assert.equal(result.basisComplete, false)
  assert.equal(result.realized, 0)
  assert.deepEqual(result.realizations, [])
  assert.deepEqual(result.openLots, [])
  assert.equal(calculatePortfolio(rows, performance, [instrument]).totalValue, null)
})
