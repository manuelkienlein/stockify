import assert from 'node:assert/strict'
import test from 'node:test'
import { calculateAnnualReport } from '../app/utils/annual-report.ts'
import type { HistoryPoint, Transaction } from '../app/utils/portfolio-data.ts'

function quote(date: string, value: number, returnPct = 0, benchmarkPct = 0, inflationPct = 0): HistoryPoint {
  return { date, value, returnPct, benchmarkPct, inflationPct, invested: 0, benchmark: 0, drawdownPct: 0 }
}

function booking(type: Transaction['type'], date: string, amount: number, fee = 0): Transaction {
  return { id: `${type}-${date}-${amount}`, type, date, amount, fee, source: 'Manuell' }
}

function near(actual: number | null, expected: number) {
  assert.ok(actual !== null && Math.abs(actual - expected) < 1e-8, `${actual} should equal ${expected}`)
}

test('January 1 contributions remain external flows when prior-year closing value is available', () => {
  const history = [quote('2025-12-31', 100, 25), quote('2026-01-01', 180, 25), quote('2026-01-31', 170, 25)]
  const transactions = [booking('deposit', '2026-01-01', 80), booking('withdrawal', '2026-01-31', 10)]
  const report = calculateAnnualReport(2026, history, transactions)!

  assert.equal(report.openingValue, 100)
  assert.equal(report.closingValue, 170)
  assert.equal(report.deposits, 80)
  assert.equal(report.withdrawals, 10)
  assert.equal(report.profit, 0)
  assert.equal(report.returnPct, 0)
  assert.equal(report.months[0]!.returnPct, 0)
  assert.equal(report.series[0]!.date, '2025-12-31')
  assert.deepEqual(report.series.map(point => point.netFlows), [0, 80, 70])
  assert.deepEqual(report.series.map(point => point.flowAdjustedValue), [100, 100, 100])
  assert.equal(report.partialStart, false)
  assert.equal(report.partialEnd, true)
})

test('relative performance and risk use annual and month-end boundaries', () => {
  const history = [
    quote('2025-12-31', 100, 20, 10, 4), quote('2026-01-31', 110, 32, 12, 4),
    quote('2026-02-28', 104.5, 25.4, 17, 4), quote('2026-03-31', 104.5, 25.4, 17, 4),
    quote('2026-04-15', 119.13, 42.956, 21, 6.08),
  ]
  const report = calculateAnnualReport(2026, history, [])!

  near(report.returnPct, 19.13)
  near(report.benchmarkPct, 10)
  near(report.excessPct, 9.13)
  near(report.realReturnPct, (1.1913 / 1.02 - 1) * 100)
  near(report.maxDrawdownPct, -5)
  assert.equal(report.drawdownPeakDate, '2026-01-31')
  assert.equal(report.drawdownLowDate, '2026-02-28')
  assert.equal(report.volatilityMonths, 3)
  near(report.volatilityPct, Math.sqrt(700))
  assert.equal(report.positiveMonths, 1)
  assert.equal(report.negativeMonths, 1)
  assert.deepEqual(report.months.slice(0, 5).map(month => month.partial), [false, false, false, true, false])
  near(report.months[3]!.returnPct, 14)
  assert.equal(report.months[4]!.returnPct, null)
})

test('the first reporting year uses a zero opening, leaves gaps blank and labels partial coverage', () => {
  const history = [
    quote('2025-04-12', 500, 0, 10), quote('2025-04-30', 510, 2, 11), quote('2025-05-31', 615, 3, 13),
    quote('2025-07-31', 609, 2, 12), quote('2025-08-31', 620, 4, 13),
  ]
  const transactions = [
    booking('deposit', '2025-04-12', 500), booking('deposit', '2025-05-14', 100),
    booking('buy', '2025-05-13', 80, 2), booking('tax', '2025-05-21', 1), booking('dividend', '2025-06-02', 3),
    booking('deposit', '2025-12-31', 500),
  ]
  const report = calculateAnnualReport(2025, history, transactions)!

  assert.equal(report.startDate, '2025-04-12')
  assert.equal(report.endDate, '2025-08-31')
  assert.equal(report.partialStart, true)
  assert.equal(report.partialEnd, true)
  assert.equal(report.openingValue, 0)
  assert.equal(report.netFlows, 600)
  assert.equal(report.profit, 20)
  assert.equal(report.taxes, 1)
  assert.equal(report.dividends, 3)
  assert.equal(report.fees, 2)
  assert.equal(report.turnover, 80)
  assert.equal(report.daysWithValuation, 5)
  assert.equal(report.months[3]!.partial, true)
  assert.equal(report.months[5]!.date, null)
  assert.equal(report.months[6]!.returnPct, null)
  assert.equal(report.volatilityMonths, 2)
  assert.equal(report.volatilityPct, null)
  assert.equal(calculateAnnualReport(2024, history, transactions), null)
})
