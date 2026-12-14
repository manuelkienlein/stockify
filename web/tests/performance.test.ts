import assert from 'node:assert/strict'
import test from 'node:test'
import { buildHoldingHistory } from '../app/features/portfolio/utils/investment-performance.ts'
import type { PricePoint, Transaction } from '../app/shared/domain/portfolio-data.ts'
import { simulateTaxScenario } from '../app/features/tax/utils/tax-scenario.ts'

const asset = { id: 'aapl' }

function transaction(id: string, type: Transaction['type'], amount: number, quantity?: number, fee = 0): Transaction {
  return { id, date: `2026-01-0${id}`, type, amount, quantity, fee, assetId: asset.id, source: 'Manuell' }
}

function nearlyEqual(actual: number, expected: number) {
  assert.ok(Math.abs(actual - expected) < 0.00001, `${actual} should equal ${expected}`)
}

test('quantity uses earlier trades when measuring drawdown in a later chart period', () => {
  const quotes: PricePoint[] = [
    { date: '2026-01-02', close: 20, open: 20, low: 20, high: 20, volume: 1 },
    { date: '2026-01-03', close: 15, open: 15, low: 15, high: 15, volume: 1 },
  ]
  const rows = [transaction('1', 'buy', 100, 10), transaction('3', 'sell', 45, 3)]
  const points = buildHoldingHistory(asset.id, rows, quotes)
  assert.deepEqual(
    points.map((point) => point.quantity),
    [10, 7],
  )
  nearlyEqual(points[1]!.drawdownPct, -25)
})

test('tax scenario caps the offset at entered gains and includes both fees and a price difference', () => {
  const lots = [
    { date: '2026-01-01', quantity: 5, unitCost: 10 },
    { date: '2026-02-01', quantity: 5, unitCost: 20 },
  ]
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
