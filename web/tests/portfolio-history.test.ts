import assert from 'node:assert/strict'
import test from 'node:test'
import { historyRange } from '../app/features/portfolio/utils/portfolio-history.ts'

test('rolling chart ranges keep the date or use the prior month end', () => {
  assert.deepEqual(historyRange('2025-03-31', 1, '2024-04-04'), { from: '2025-02-28', to: '2025-03-31' })
  assert.deepEqual(historyRange('2024-03-31', 1, '2024-02-25'), { from: '2024-02-29', to: '2024-03-31' })
  assert.deepEqual(historyRange('2025-07-14', 3, '2025-01-05'), { from: '2025-04-14', to: '2025-07-14' })
})

test('rolling history starts one day before the first booking when it falls within the period', () => {
  assert.deepEqual(historyRange('2025-03-31', 12, '2025-02-28'), { from: '2025-02-27', to: '2025-03-31' })
})

test('annual reports include a previous year end and respect the server cutoff', () => {
  assert.deepEqual(historyRange('2025-03-31', 12, '2024-01-03', 2025), { from: '2024-12-31', to: '2025-03-31' })
  assert.deepEqual(historyRange('2025-03-31', 12, '2024-01-03', 2024), { from: '2023-12-31', to: '2024-12-31' })
  assert.deepEqual(historyRange('2025-03-31', 12, '1900-01-01', 1900), { from: '1900-01-01', to: '1900-12-31' })
})
