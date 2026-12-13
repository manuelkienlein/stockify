import assert from 'node:assert/strict'
import test from 'node:test'
import { fetchMarketQuotes } from '../app/features/research/api/research-backend.ts'

test('manual EUR marks fill or override individual days without hiding the imported price history', async (context) => {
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
    { date: '2026-03-03', source: 'FEED', currency: 'EUR', close: '51' },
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
