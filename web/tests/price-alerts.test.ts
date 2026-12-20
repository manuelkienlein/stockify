import test from 'node:test'
import assert from 'node:assert/strict'
import { alertPreview, thresholdInput } from '../app/features/price-alerts/utils/rules.ts'

const quote = { date: '2025-01-03', currency: 'EUR', close: '102', peak: '120' }

test('accepts German decimals and excludes zero, out-of-range values and ambiguous separators', () => {
  assert.equal(thresholdInput(' 15,25 ', 'DRAWDOWN'), '15.25')
  assert.equal(thresholdInput('100.01', 'AT_OR_ABOVE'), '100.01')
  for (const amount of ['0', '100', '-3', '101', '1.000,00', '1e2', '', '0.0000000000000000001']) {
    assert.equal(thresholdInput(amount, 'DRAWDOWN'), null)
  }
})

test('the preview warns for exact matches and does not round to the nearest cent', () => {
  assert.deepEqual(alertPreview(quote, 'DRAWDOWN', '15'), { target: '102', triggered: true })
  const higher = { ...quote, close: '102.000000000000000001' }
  assert.equal(alertPreview(higher, 'DRAWDOWN', '15')?.triggered, false)
  assert.equal(alertPreview(higher, 'AT_OR_BELOW', '102')?.triggered, false)
  assert.equal(alertPreview(higher, 'AT_OR_ABOVE', '102')?.triggered, true)
  assert.equal(alertPreview(quote, 'AT_OR_BELOW', '102')?.triggered, true)
  assert.equal(alertPreview({ ...quote, close: null, peak: null, date: null }, 'DRAWDOWN', '15'), null)
})
