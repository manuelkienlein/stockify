import assert from 'node:assert/strict'
import test from 'node:test'
import { buildHoldingHistory, calculateInvestmentPerformance } from '../app/utils/investment-performance.ts'
import { demoAssets, demoTransactions } from '../app/utils/portfolio-data.ts'
import type { PricePoint, Transaction } from '../app/utils/portfolio-data.ts'
import { simulateTaxScenario } from '../app/utils/tax-scenario.ts'

const asset = demoAssets.find(item => item.id === 'aapl')!

function transaction(id: string, type: Transaction['type'], amount: number, quantity?: number, fee = 0): Transaction {
  return { id, date: `2026-01-0${id}`, type, amount, quantity, fee, assetId: asset.id, source: 'Manuell' }
}

function nearlyEqual(actual: number, expected: number) {
  assert.ok(Math.abs(actual - expected) < 0.00001, `${actual} should equal ${expected}`)
}

test('FIFO uses the oldest buys for a partial sale and reconciles returns with cash flows', () => {
  const rows = [
    transaction('1', 'buy', 100, 10, 2), transaction('2', 'buy', 200, 10, 2),
    transaction('3', 'sell', 240, 12, 1), transaction('4', 'dividend', 5),
    transaction('5', 'tax', 2), transaction('6', 'fee', 3),
  ]
  const result = calculateInvestmentPerformance(rows.toReversed()).get(asset.id)!

  nearlyEqual(result.realized, 96.6)
  assert.equal(result.quantity, 8)
  assert.equal(result.openLots[0]?.date, '2026-01-02')
  nearlyEqual(result.openCost, 161.6)
  nearlyEqual(result.total, result.marketValue + 239 - 304 + 5 - 2 - 3)
  nearlyEqual(result.returnPct!, result.total / 304 * 100)
})

test('closed positions keep their realized result independently of the current quote', () => {
  const result = calculateInvestmentPerformance(demoTransactions).get('tsla')!
  assert.equal(result.quantity, 0)
  assert.equal(result.unrealized, 0)
  nearlyEqual(result.realized, -364.4)
  nearlyEqual(result.total, result.realized)
})

test('quantity uses earlier trades when measuring drawdown in a later chart period', () => {
  const quotes: PricePoint[] = [
    { date: '2026-01-02', close: 20, open: 20, low: 20, high: 20, volume: 1 },
    { date: '2026-01-03', close: 15, open: 15, low: 15, high: 15, volume: 1 },
  ]
  const rows = [transaction('1', 'buy', 100, 10), transaction('3', 'sell', 45, 3)]
  const points = buildHoldingHistory(asset.id, rows, quotes)
  assert.deepEqual(points.map(point => point.quantity), [10, 7])
  nearlyEqual(points[1]!.drawdownPct, -25)
})

test('tax scenario caps the offset at entered gains and includes both fees and a price difference', () => {
  const lots = [{ date: '2026-01-01', quantity: 5, unitCost: 10 }, { date: '2026-02-01', quantity: 5, unitCost: 20 }]
  const input = { quantity: 8, sellPrice: 8, buyPrice: 8.5, sellFee: 1, buyFee: 2, eligibleGains: 30, rate: 26.375 }
  const { result } = simulateTaxScenario(input, lots)
  assert.ok(result)
  assert.equal(result.historicalCost, 110)
  assert.equal(result.offset, 30)
  assert.equal(result.unusedLoss, 17)
  nearlyEqual(result.taxReduction, 7.9125)
  assert.equal(result.turnoverCashFlow, -7)
  assert.equal(result.laterGainDifference, 40)

  assert.equal(simulateTaxScenario({ ...input, eligibleGains: 0 }, lots).result?.taxReduction, 0)
  assert.ok(simulateTaxScenario({ ...input, quantity: 11 }, lots).error)
})
