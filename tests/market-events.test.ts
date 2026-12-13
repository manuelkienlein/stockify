import assert from 'node:assert/strict'
import test from 'node:test'
import { compareTransactions } from '../app/shared/domain/portfolio-data.ts'
import { stockifyApi } from '../app/features/portfolio/api/stockify-api.ts'
import { tradeAmount, transactionDecimal } from '../app/features/transactions/utils/transaction-csv.ts'

test('catalog splits precede trades on the ex-date, without reordering broker timestamps', () => {
  const date = '2024-06-11'
  const split = { date, corporateActionId: 'split' }
  const sell = { date, timestamp: date + 'T09:00:00Z' }
  assert.ok(compareTransactions(split, sell) < 0)
  assert.ok(compareTransactions(sell, split) > 0)
  assert.ok(compareTransactions({ date }, sell) > 0)
  assert.ok(compareTransactions({ date: '2024-06-10' }, split) < 0)
})

test('manual foreign trades submit exact units and prices plus an explicit settlement rate', async () => {
  const originalFetch = globalThis.$fetch
  const exact = { amount: '1.01', fee: '0.05', unitPrice: '1.005000000000000001', quantity: '1' }
  assert.equal(tradeAmount(exact.quantity, exact.unitPrice), exact.amount)
  const foreign = { currency: 'USD', eurPerUnit: transactionDecimal('0,901234567890123456')! }
  const requests: { path: string; body: Record<string, unknown> }[] = []
  globalThis.$fetch = {
    create: () => (path: string, options: { body: Record<string, unknown> }) =>
      requests.push({ path, body: options.body }),
  } as unknown as typeof $fetch
  try {
    const api = stockifyApi('http://localhost:8080', () => 'fx-test')
    const trade = {
      date: '2024-06-11',
      assetId: 'acme',
      type: 'buy' as const,
      amount: 1.01,
      fee: 0.05,
      price: 1.005,
      quantity: 1,
      exactAmounts: exact,
      source: 'Manuell' as const,
    }
    await api.add({ ...trade, foreign })
    await api.add(trade)
    assert.equal(requests[0]?.path, '/api/v1/portfolios/fx-test/foreign-transactions')
    assert.equal(requests[0]?.body.eurPerUnit, '0.901234567890123456')
    assert.deepEqual(requests[0]?.body.booking, { ...requests[1]?.body, currency: 'USD', ...exact })
    assert.equal(requests[1]?.path, '/api/v1/portfolios/fx-test/transactions')
    assert.equal(requests[1]?.body.currency, 'EUR')
  } finally {
    globalThis.$fetch = originalFetch
  }
})
