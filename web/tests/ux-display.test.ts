import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import { fromInstrument } from '../app/features/catalog/api/instruments.ts'
import { reportSources, sourceLabel, syncSource } from '../app/features/catalog/utils/sync-source.ts'
import { selectedInstruments } from '../app/features/catalog/utils/sync-selection.ts'
import { catalogProgress, syncProgress } from '../app/features/catalog/utils/sync-progress.ts'
import { bookingAmount, valuationDisplay } from '../app/features/portfolio/utils/display.ts'
import { estimatedExpiry } from '../app/features/auth/utils/api-keys.ts'
import { changedFields } from '../app/features/transactions/utils/import-conflicts.ts'
import { parseTransactionCsv } from '../app/features/transactions/utils/transaction-csv.ts'
import { money } from '../app/shared/utils/format.ts'

const asset = fromInstrument({
  id: 'demo',
  name: 'Beispiel',
  symbol: 'TEST',
  isin: 'US0378331005',
  kind: 'STOCK',
  currency: 'USD',
  quoteCurrency: 'USD',
  close: '217.43',
  quoteDate: '2026-12-10',
})

test('catalog progress follows the reported stage and only counts committed changes', () => {
  const pending = { stage: null, changed: 0 }
  assert.equal(catalogProgress({ ...pending, state: 'QUEUED' }), 'Abgleich vorgemerkt')
  assert.match(catalogProgress({ state: 'RUNNING', stage: 'DOWNLOADING', changed: 0 }), /heruntergeladen/)
  assert.match(catalogProgress({ state: 'RUNNING', stage: 'IMPORTING', changed: 0 }), /übernommen/)
  assert.equal(catalogProgress({ ...pending, state: 'SUCCEEDED' }), 'Bereits aktuell')
  assert.equal(catalogProgress({ ...pending, state: 'SUCCEEDED', changed: 3 }), '3 Änderungen übernommen')
  assert.equal(catalogProgress({ ...pending, state: 'FAILED' }), 'Abgleich fehlgeschlagen')
})

test('connected manual sync defaults to Market Data and identifies the selected direct provider', () => {
  assert.equal(syncSource(true, false), 'MARKET_DATA')
  assert.equal(syncSource(true, true), 'DIRECT')
  assert.equal(syncSource(false, false), 'DIRECT')
  assert.equal(sourceLabel('MARKET_DATA', 'SEC_REPORTS'), 'Market Data')
  assert.equal(sourceLabel('DIRECT', 'SEC_REPORTS'), 'SEC EDGAR direkt')
  assert.equal(sourceLabel('DIRECT', 'EODHD_REPORTS'), 'EODHD direkt')
  assert.equal(sourceLabel('DIRECT', 'PRICES'), 'EODHD direkt')
})

test('instrument progress distinguishes up-to-date and empty data and retains partial saves', () => {
  const counts = syncProgress({
    outcomes: [
      { instrumentId: 'updated', latestPriceDate: '2026-01-02', state: 'SAVED', saved: 8, message: null },
      { instrumentId: 'current', latestPriceDate: '2026-01-02', state: 'SAVED', saved: 0, message: null },
      { instrumentId: 'missing', latestPriceDate: null, state: 'NO_DATA', saved: 0, message: null },
      { instrumentId: 'partial', latestPriceDate: '2026-01-02', state: 'FAILED', saved: 2, message: 'Berichte fehlen' },
    ],
  })
  assert.deepEqual(counts, { saved: 1, current: 1, empty: 1, failed: 1, records: 10 })
})

test('catalog prices never stand in for a missing EUR portfolio mark', () => {
  const usd = valuationDisplay({ ...asset, price: 123, priceCurrency: 'USD', valuationKind: 'MARKET' }, 'USD')
  assert.equal(usd.value, money(123, 2, 'USD'))
  const fallback = valuationDisplay(asset)
  assert.equal(fallback.value, 'Bewertung fehlt')
  assert.match(fallback.detail, /217,43 USD · 10.12.2026/)
  assert.equal(valuationDisplay({ ...asset, priceCurrency: 'EUR' }).value, 'Bewertung fehlt')
  const quote = valuationDisplay({
    ...asset,
    price: 208.2,
    priceCurrency: 'EUR',
    valuationKind: 'MARKET',
    valuationSource: 'Börse',
  })
  assert.equal(quote.value, money(208.2))
  assert.equal(quote.detail, 'Börse · 10.12.2026')
})

test('cash effects include fees, taxes have opposite signs, splits affect units', () => {
  const trade = { amount: 418.5, fee: 1 }
  assert.equal(bookingAmount({ ...trade, type: 'buy' }), money(-419.5))
  assert.equal(bookingAmount({ ...trade, type: 'sell' }), '+' + money(417.5))
  assert.equal(bookingAmount({ ...trade, type: 'buy' }, 'USD'), money(-419.5, 2, 'USD'))
  for (const type of ['fee', 'tax', 'withdrawal'] as const)
    assert.equal(bookingAmount({ amount: 2, fee: 0, type }), money(-2))
  for (const type of ['taxRefund', 'deposit', 'dividend', 'interest'] as const)
    assert.equal(bookingAmount({ amount: 2, fee: 0, type }), '+' + money(2))
  assert.equal(bookingAmount({ type: 'split', amount: 0, fee: 0, quantity: -10 }), '-10 Stück')
})

test('the sample shows a partial import without Apple and the exact affected lines', () => {
  const csv = readFileSync(new URL('../public/demo-transaktionen.csv', import.meta.url), 'utf8')
  const partial = parseTransactionCsv(csv, [])
  assert.deepEqual(partial.sourceLines, [2])
  assert.deepEqual(
    partial.issues.map((i) => i.line),
    [3, 4],
  )
  const complete = parseTransactionCsv(csv, [asset])
  assert.deepEqual(complete.issues, [])
  assert.deepEqual(complete.sourceLines, [2, 3, 4])
})

test('conflicts compare exact decimals without showing harmless differences in precision', () => {
  const before = { date: '2026-12-01', type: 'TAX' as const, fee: '0.00', amount: '2.40', note: 'private' }
  const fields = changedFields({
    inputIndex: 0,
    previous: before,
    incoming: { ...before, fee: '0', amount: '2.400000000000000001', note: 'ignored' },
  })
  assert.deepEqual(fields, [{ label: 'Betrag', previous: '2,4', incoming: '2,400000000000000001' }])
})

test('a filtered sync can request one instrument without sending the 25 hidden IDs', () => {
  const rows = Array.from({ length: 26 }, (_, i) => ({ id: String(i) }))
  const selection = new Set([...rows.map((row) => row.id), 'ineligible'])
  const scope = selectedInstruments(rows, rows.slice(5, 6), selection)
  assert.equal(scope.all.length, 26)
  assert.deepEqual(scope.visible, ['5'])
  assert.deepEqual(selectedInstruments(rows, rows, new Set()).all, [])
})

test('token previews handle leap days, day durations, and unlimited lifetimes', () => {
  const now = new Date('2024-02-29T22:15:00Z')
  assert.equal(estimatedExpiry('P1Y', now)?.toISOString(), '2025-02-28T22:15:00.000Z')
  assert.equal(estimatedExpiry('P30D', now)?.toISOString(), '2024-03-30T22:15:00.000Z')
  assert.equal(estimatedExpiry('UNLIMITED', now), null)
})

test('report selection defaults to Market Data when connected, keeping both direct providers available', () => {
  const connected = reportSources(true)
  assert.deepEqual(
    connected.map(({ source, provider }) => [source, provider]),
    [
      ['MARKET_DATA', 'SEC'],
      ['MARKET_DATA', 'EODHD'],
      ['DIRECT', 'SEC'],
      ['DIRECT', 'EODHD'],
    ],
  )
  assert.equal(new Set(connected.map((option) => option.label)).size, 4)
  assert.deepEqual(reportSources(false), connected.slice(2))
})
