import { readPortfolioSummary, type ApiSummary } from '../app/features/portfolio/api/portfolio-api-model.ts'
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { loadPortfolio } from '../app/features/portfolio/api/load-portfolio.ts'
import { instrumentApi } from '../app/features/catalog/api/instruments.ts'
import { ledgerFilters, stockifyApi } from '../app/features/portfolio/api/stockify-api.ts'
import { staleFxRates, staleMarketPrices } from '../app/features/portfolio/utils/display.ts'
import { changeWatched } from '../app/features/watchlist/utils/watchlist.ts'

type Options = { method?: string; query?: Record<string, unknown>; body?: unknown; signal?: AbortSignal }

function mockApi(t: import('node:test').TestContext, handle: (path: string, options: Options) => unknown) {
  const previous = globalThis.$fetch
  globalThis.$fetch = { create: () => handle } as unknown as typeof $fetch
  t.after(() => {
    globalThis.$fetch = previous
  })
  return stockifyApi('/backend', () => 'test')
}

test('a watchlist edit issues one write and no reads, a failed write preserves state', async (t) => {
  let list = ['old']
  const requests: string[] = []
  const api = mockApi(t, async (path, options) => {
    requests.push(options.method + ' ' + path)
    if (path.endsWith('failed')) throw new Error('offline')
  })
  const toggle = (id: string) =>
    changeWatched(
      api,
      id,
      () => list,
      (ids) => {
        list = ids
      },
    )
  await toggle('new')
  assert.deepEqual(requests, ['PUT /api/v1/portfolios/test/watchlist/new'])
  assert.deepEqual(list, ['old', 'new'])
  await assert.rejects(toggle('failed'), /offline/)
  assert.deepEqual(list, ['old', 'new'])
  await Promise.all([toggle('new'), toggle('another')])
  assert.deepEqual(list, ['old', 'another'])
  assert.equal(requests.length, 4)
})

test('the table reads a single page and export uses the same filters across all pages in booking order', async (t) => {
  const queries: Options['query'][] = []
  const signal = new AbortController().signal
  const api = mockApi(t, async (path, options) => {
    assert.equal(path, '/api/v1/portfolios/test/transactions')
    assert.equal(options.signal, signal)
    queries.push(options.query)
    const offset = Number(options.query?.offset)
    return {
      items: [{ id: String(offset), date: '2025-03-01', type: 'TAX_REFUND', fee: '0', amount: '1.01', source: 'CSV' }],
      total: 2,
    }
  })
  const filters = ledgerFilters(' ABC ', 'taxRefund', '2025')
  assert.deepEqual(filters, { q: 'ABC', type: 'TAX_REFUND', from: '2025-01-01', to: '2025-12-31' })
  assert.deepEqual(ledgerFilters(' ', 'all', 'all'), {})
  await api.transactionPage({ ...filters, offset: 1, limit: 1, newestFirst: true }, signal)
  assert.deepEqual(queries, [{ ...filters, offset: 1, limit: 1, newestFirst: true }])
  const exported = await api.transactions(filters, signal)
  assert.deepEqual(
    exported.map((item) => item.id),
    ['0', '1'],
  )
  assert.deepEqual(
    queries.slice(1),
    [0, 1].map((offset) => ({ ...filters, offset, limit: 200 })),
  )
})

test('catalogue lookup deduplicates IDs, skips empty portfolios and bounds request sizes', async (t) => {
  const batches: string[][] = []
  mockApi(t, async (path, options) => {
    assert.equal(path, '/api/v1/instruments/lookup')
    batches.push(options.body as string[])
    return []
  })
  const instruments = instrumentApi('/backend')
  await instruments.lookup([])
  assert.equal(batches.length, 0)
  await instruments.lookup(['0', ...Array.from({ length: 501 }, (_, index) => String(index))])
  assert.deepEqual(
    batches.map((batch) => batch.length),
    [500, 1],
  )
})

test('dashboard reads four recent bookings and only missing instruments after a ledger edit', async (t) => {
  const calls: string[] = []
  const api = mockApi(t, async (path, options) => {
    const endpoint = path.split('/').at(-1)!
    calls.push(endpoint)
    switch (endpoint) {
      case 'summary':
        return { positions: [{ instrumentId: 'held' }] }
      case 'watchlist':
        return ['watch', 'held']
      case 'overview':
        return { instrumentIds: ['sold', 'held'], total: 10000 }
      case 'transactions':
        assert.deepEqual(options.query, { limit: 4, newestFirst: true })
        return { items: [], total: 10000 }
      case 'lookup':
        assert.deepEqual(options.body, ['sold', 'held', 'watch'])
        return ['sold', 'held', 'watch'].map((id) => ({ id, kind: 'ETF', name: id }))
      default:
        throw new Error('Unexpected request ' + path)
    }
  })
  const { lookup } = instrumentApi('/backend')
  const { book } = await loadPortfolio(api, lookup, null)
  assert.deepEqual(calls, ['summary', 'overview', 'transactions', 'watchlist', 'lookup'])
  calls.length = 0
  await loadPortfolio(api, lookup, book)
  assert.deepEqual(calls, ['summary', 'overview', 'transactions'])
})

test('incomplete catalogue responses keep all holdings, valuation gaps and FX details from the summary', () => {
  const fx = { currency: 'USD', originalPrice: '10', exchangeRate: '0.92', rateDate: '2025-01-02', source: 'MANUAL' }
  const position = {
    instrumentId: 'missing',
    name: 'Test stock',
    symbol: 'ABC',
    kind: 'STOCK',
    quantity: '2',
    costBasis: '10',
    marketValue: '18.4',
    unrealizedProfit: '8.4',
    realizedProfit: '0',
    basisComplete: true,
    valuation: { price: '9.2', date: '2025-01-02', kind: 'MARKET', source: 'MANUAL', splitAdjusted: false, fx },
  } as const
  const summary: ApiSummary = {
    portfolioId: 'test',
    asOf: '2025-01-02',
    currency: 'EUR',
    cash: '0',
    netContributions: '10',
    marketValue: null,
    totalValue: null,
    unrealizedProfit: null,
    realizedProfit: '0',
    dividends: '0',
    interest: '0',
    fees: '0',
    taxPaid: '0',
    taxRefunded: '0',
    valuationComplete: false,
    realizedProfitComplete: true,
    realizedTrades: [],
    warnings: [],
    assetResults: [],
    positions: [
      position,
      { ...position, instrumentId: 'unpriced', valuation: null, marketValue: null, unrealizedProfit: null },
    ],
  }
  const portfolio = readPortfolioSummary(summary, [])
  assert.equal(portfolio.positions.length, 2)
  assert.equal(portfolio.positions[0]?.asset.price, 9.2)
  assert.equal(portfolio.positions[0]?.asset.valuationFx, fx)
  assert.equal(portfolio.positions[1]?.value, null)
  assert.equal(portfolio.totalValue, null)
  assert.deepEqual(staleFxRates(summary), [])

  const warning = { code: 'STALE_FX_RATE', date: '2025-01-08', transactionId: null, quantity: '2' }
  const converted = { ...position, valuation: { ...position.valuation, date: warning.date } }
  const carried: ApiSummary = {
    ...summary,
    asOf: warning.date,
    valuationComplete: true,
    marketValue: '36.8',
    totalValue: '36.8',
    positions: [converted, { ...converted, instrumentId: 'second' }],
    warnings: [converted.instrumentId, 'second'].map((instrumentId) => ({ ...warning, instrumentId })),
  }
  assert.equal(readPortfolioSummary(carried, []).totalValue, 36.8)
  assert.deepEqual(staleFxRates(carried), ['USD vom 02.01.2025'])
  assert.deepEqual(staleFxRates({ ...carried, warnings: [] }), [])
  assert.deepEqual(staleMarketPrices(carried), [])
  assert.deepEqual(
    staleMarketPrices({
      ...carried,
      asOf: '2025-01-13',
      warnings: [{ ...warning, code: 'STALE_MARKET_PRICE', instrumentId: converted.instrumentId, date: '2025-01-13' }],
    }),
    ['Test stock · Kurs vom 08.01.2025'],
  )
})
