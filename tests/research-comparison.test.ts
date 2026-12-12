import assert from 'node:assert/strict'
import test from 'node:test'
import { comparePricePerformance } from '../app/features/research/utils/research-comparison.ts'

test('comparison starts both instruments on their first shared close and uses only shared dates', () => {
  const primary = [
    { date: '2026-03-05', close: 100 },
    { date: '2026-03-04', close: 125 },
    { date: '2026-03-01', close: 50 },
    { date: '2026-03-02', close: 100 },
  ]
  const comparison = [
    { date: '2026-03-02', close: 8 },
    { date: '2026-03-03', close: 16 },
    { date: '2026-03-04', close: 6 },
  ]

  assert.deepEqual(comparePricePerformance(primary, comparison), [
    { date: '2026-03-02', primaryReturnPct: 0, comparisonReturnPct: 0 },
    { date: '2026-03-04', primaryReturnPct: 25, comparisonReturnPct: -25 },
  ])
})

test('comparison rebases within the supplied window and skips invalid closes', () => {
  const primary = [
    { date: '2026-03-02', close: 100 },
    { date: '2026-03-03', close: 0 },
    { date: '2026-03-04', close: 50 },
    { date: '2026-03-05', close: 75 },
    { date: '2026-03-06', close: 100 },
  ]
  const comparison = [
    { date: '2026-03-02', close: 10 },
    { date: '2026-03-03', close: 20 },
    { date: '2026-03-04', close: 40 },
    { date: '2026-03-05', close: Number.NaN },
    { date: '2026-03-06', close: 20 },
  ]

  assert.deepEqual(comparePricePerformance(primary.slice(1), comparison), [
    { date: '2026-03-04', primaryReturnPct: 0, comparisonReturnPct: 0 },
    { date: '2026-03-06', primaryReturnPct: 100, comparisonReturnPct: -50 },
  ])
  assert.deepEqual(comparePricePerformance(primary.slice(0, 1), comparison.slice(1)), [])
})
