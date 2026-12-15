import assert from 'node:assert/strict'
import test from 'node:test'
import { fromInstrument } from '../app/features/catalog/api/instruments.ts'
import { fetchMarketQuotes } from '../app/features/research/api/research-backend.ts'

test('research keeps the selected manual marks and the rest of the price history', async (context) => {
  const items = [
    {
      date: '2026-03-02',
      source: 'FEED',
      currency: 'EUR',
      open: '49',
      high: '51',
      low: '48',
      close: '50',
      volume: '10',
    },
    { date: '2026-03-03', source: 'FEED', currency: 'USD', close: '51' },
    { date: '2026-03-03', source: 'MANUAL', currency: 'EUR', close: '53', recordedAt: '2026-03-03T08:15:00Z' },
    { date: '2026-03-04', source: 'MANUAL', currency: 'EUR', close: '54' },
  ]
  const runtime = globalThis as typeof globalThis & { $fetch: unknown }
  const previous = runtime.$fetch
  runtime.$fetch = { create: () => async () => ({ items, total: items.length }) } as unknown as typeof $fetch
  context.after(() => {
    runtime.$fetch = previous
  })
  const market = await fetchMarketQuotes(
    'http://127.0.0.1:8080',
    'fixture',
    new AbortController().signal,
    'EUR',
    'MANUAL',
  )
  assert.equal(market?.source, 'FEED · Manuell')
  assert.deepEqual(
    market?.points.map((point) => point.close),
    [50, 53, 54],
  )
  assert.equal(market?.points[1]?.recordedAt, '2026-03-03T08:15:00Z')
  assert.deepEqual(
    market?.points.map((point) => [point.hasOhlc, point.hasVolume]),
    [
      [true, true],
      [false, false],
      [false, false],
    ],
  )
})

test('research uses the selected daily prices even when the preferred feed changes between dates', async (context) => {
  const items = [
    { date: '2025-01-03', source: 'EODHD.X.US', currency: 'EUR', close: '101' },
    { date: '2025-01-06', source: 'EODHD.X.F', currency: 'EUR', close: '103' },
  ]
  const runtime = globalThis as typeof globalThis & { $fetch: unknown }
  const old = runtime.$fetch
  runtime.$fetch = {
    create: () => async (_path: string, opts: { query: { preferred: boolean } }) => {
      assert.equal(opts.query.preferred, true)
      return { items, total: items.length }
    },
  } as unknown as typeof $fetch
  context.after(() => {
    runtime.$fetch = old
  })
  const result = await fetchMarketQuotes('', 'fixture', new AbortController().signal, 'EUR', 'EODHD.X.US')
  assert.deepEqual(
    result?.points.map((row) => row.close),
    [101, 103],
  )
})

test('catalog retains signed daily changes and distinguishes a flat day from a missing comparison', () => {
  const item = { id: 'example', name: 'Example', symbol: 'EX', currency: 'EUR', kind: 'STOCK' }
  for (const quoteSource of ['MANUAL', 'EODHD.EX.F', 'CSV']) {
    for (const dailyChangePct of ['-2.5', '0', '3.25', null]) {
      assert.equal(
        fromInstrument({ ...item, quoteSource, dailyChangePct }).dailyChangePct,
        dailyChangePct == null ? null : Number(dailyChangePct),
      )
    }
  }
})

test('research adjusts candles and closes for splits only, including reverse splits', async (context) => {
  const items = [
    {
      date: '2025-01-03',
      source: 'EODHD.X.US',
      currency: 'EUR',
      open: '96',
      high: '102',
      low: '94',
      close: '100',
      splitAdjustedClose: '50',
      adjustedClose: '43',
      volume: '123',
    },
    { date: '2025-01-06', source: 'EODHD.X.US', currency: 'EUR', close: '25', splitAdjustedClose: '50' },
    { date: '2025-01-07', source: 'MANUAL', currency: 'EUR', close: '50', splitAdjustedClose: '50' },
  ]
  const runtime = globalThis as typeof globalThis & { $fetch: unknown }
  const old = runtime.$fetch
  runtime.$fetch = { create: () => async () => ({ items, total: items.length }) } as unknown as typeof $fetch
  context.after(() => {
    runtime.$fetch = old
  })
  const result = await fetchMarketQuotes('', 'fixture', new AbortController().signal)
  assert.deepEqual(
    result?.points.map((row) => [row.open, row.high, row.low, row.close, row.volume, row.splitFactor]),
    [
      [48, 51, 47, 50, 123, 0.5],
      [50, 50, 50, 50, 0, 2],
      [50, 50, 50, 50, 0, 1],
    ],
  )
})
