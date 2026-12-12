import { test } from 'node:test'
import assert from 'node:assert/strict'
import { financialValue } from '../app/features/research/utils/company-metrics.ts'
import type { FinancialPeriod } from '../app/features/research/api/research-backend.ts'

const row: FinancialPeriod = {
  fiscalYear: 2025,
  fiscalPeriod: 'FY',
  periodEnd: '2025-12-31',
  source: 'MANUAL',
  currency: 'EUR',
  revenue: '125',
  operatingIncome: '-25',
  eps: '0',
}
const prior: FinancialPeriod = { ...row, fiscalYear: 2024, periodEnd: '2024-12-31', revenue: '100' }

test('growth compares the same fiscal period, source and currency one year apart', () => {
  assert.equal(financialValue('revenueGrowth', row, prior), 25)
  for (const change of [
    { fiscalYear: 2023 },
    { fiscalPeriod: 'Q4' as const },
    { currency: 'USD' },
    { source: 'OTHER' },
    { revenue: '0' },
  ]) {
    assert.equal(financialValue('revenueGrowth', row, { ...prior, ...change }), null)
  }
})
test('metrics distinguish losses, zero and missing values and calculate annual P/E when needed', () => {
  assert.equal(financialValue('operatingMargin', row), -20)
  assert.equal(financialValue('operatingMargin', { ...row, revenue: null }), null)
  assert.equal(financialValue('eps', row), 0)
  assert.equal(financialValue('freeCashFlow', row), null)
  assert.equal(financialValue('pe', { ...row, yearEndPe: '16' }), 16)
  assert.equal(financialValue('pe', { ...row, pe: '18' }), 18)
  assert.equal(financialValue('pe', { ...row, eps: '2', periodEndClose: '40' }), 20)
  assert.equal(financialValue('pe', { ...row, fiscalPeriod: 'Q4', eps: '2', periodEndClose: '40' }), null)
})

test('historical multiples use the period close and the reported per-share amounts', () => {
  const report = { ...row, periodEndClose: '40', bookValuePerShare: '16', dividendPerShare: '1.2' }
  assert.equal(financialValue('priceBook', report), 2.5)
  assert.equal(financialValue('dividendYield', report), 3)
  assert.equal(financialValue('dividendYield', { ...report, dividendPerShare: '0' }), 0)
  assert.equal(financialValue('dividendYield', { ...report, fiscalPeriod: 'Q4' }), null)
  for (const bookValuePerShare of [null, '0', '-16']) {
    assert.equal(financialValue('priceBook', { ...report, bookValuePerShare }), null)
  }
  assert.equal(financialValue('priceBook', { ...report, periodEndClose: null }), null)
  assert.equal(financialValue('netMargin', { ...row, netIncome: '-25' }), -20)
  assert.equal(financialValue('freeCashFlowMargin', { ...row, freeCashFlow: '10' }), 8)
})

test('manually saved ratios take precedence and clearing them restores the calculation', () => {
  const reported = {
    ...row,
    yearEndPe: '16',
    pe: '15',
    priceBook: '2',
    dividendYield: '0',
    bookValuePerShare: '10',
    periodEndClose: '30',
    dividendPerShare: '1.2',
    netIncome: '25',
    freeCashFlow: '10',
    operatingMargin: '-8',
    netMargin: '-4',
    freeCashFlowMargin: '3',
    revenueGrowth: '-2',
  }
  for (const key of [
    'pe',
    'priceBook',
    'dividendYield',
    'operatingMargin',
    'netMargin',
    'freeCashFlowMargin',
    'revenueGrowth',
  ] as const) {
    assert.equal(financialValue(key, reported, prior), Number(reported[key]))
  }
  assert.equal(financialValue('priceBook', { ...reported, priceBook: null }), 3)
  assert.equal(financialValue('operatingMargin', { ...reported, operatingMargin: null }), -20)
  assert.equal(financialValue('dividendYield', { ...reported, fiscalPeriod: 'Q4' }), null)
})
