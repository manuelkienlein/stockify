import assert from 'node:assert/strict'
import test from 'node:test'
import { drawdownInRange } from '../app/features/research/utils/research-drawdown.ts'

const quotes = [
  { date: '2026-01-02', close: 200 },
  { date: '2026-02-02', close: 100 },
  { date: '2026-02-05', close: 125 },
  { date: '2026-02-10', close: 100 },
  { date: '2026-02-12', close: 140 },
]

test('drawdown rebases its high in the selected window and excludes later closes', () => {
  const all = drawdownInRange(quotes, '2026-01-02', '2026-02-12')
  const selected = drawdownInRange(quotes, '2026-02-01', '2026-02-10')

  assert.equal(all.maximum, -50)
  assert.equal(selected.maximum, -20)
  assert.deepEqual(selected.points, [
    { date: '2026-02-02', drawdownPct: 0 },
    { date: '2026-02-05', drawdownPct: 0 },
    { date: '2026-02-10', drawdownPct: -20 },
  ])
})

test('an empty or single-close drawdown window does not report a maximum loss', () => {
  assert.equal(drawdownInRange(quotes, '2026-02-06', '2026-02-09').maximum, null)
  assert.equal(drawdownInRange(quotes, '2026-02-10', '2026-02-10').maximum, null)
  assert.equal(drawdownInRange(quotes, '2026-02-10', '2026-02-12').maximum, 0)
})
