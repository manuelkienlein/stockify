import { checkImportMappings } from './check-import-mappings.mjs'
import { checkApi } from './check-api.mjs'
import { checkPriceFeeds } from './check-price-feeds.mjs'
import { checkMarketEvents } from './check-market-events.mjs'
import assert from 'node:assert/strict'
import { randomBytes, randomUUID } from 'node:crypto'

const baseUrl = new URL(process.env.STOCKIFY_API_URL ?? `http://127.0.0.1:${process.env.STOCKIFY_API_PORT ?? '8080'}`)
assert.ok(
  baseUrl.protocol === 'http:' && ['127.0.0.1', 'localhost', '[::1]'].includes(baseUrl.hostname) &&
  !baseUrl.username && !baseUrl.password,
  'Use a local HTTP endpoint for the Stockify smoke test',
)

const credentials = { email: process.env.STOCKIFY_SMOKE_EMAIL, password: process.env.STOCKIFY_SMOKE_PASSWORD }
assert.ok(credentials.email && credentials.password, 'Set STOCKIFY_SMOKE_EMAIL and STOCKIFY_SMOKE_PASSWORD for a disposable database.')

const portfolioCollection = '/api/v1/portfolios'
let adminSession

async function request(path, {
  method = 'GET', body, status = 200, contentType, bearer, session = adminSession, csrf = true, withHeaders = false,
} = {}) {
  const headers = {}
  if (body !== undefined) headers['Content-Type'] = Buffer.isBuffer(body) ? 'application/octet-stream' : 'application/json'
  if (csrf && method !== 'GET') headers['X-Stockify-Request'] = '1'
  if (session) headers.Cookie = session
  if (bearer) headers.Authorization = 'Bearer ' + bearer
  const response = await fetch(new URL(path, baseUrl), {
    method, headers,
    body: Buffer.isBuffer(body) || body === undefined ? body : JSON.stringify(body),
    redirect: 'error',
    signal: AbortSignal.timeout(15_000),
  })
  const text = await response.text()
  const expectedStatuses = Array.isArray(status) ? status : [status]
  assert.ok(expectedStatuses.includes(response.status), `${method} ${path}: expected ${expectedStatuses.join(' or ')}, got ${response.status}`)
  const receivedContentType = response.headers.get('content-type')?.split(';')[0]
  if (contentType) {
    assert.equal(receivedContentType, contentType, `${method} ${path}`)
  }
  let data
  if (text) data = receivedContentType?.endsWith('json') ? JSON.parse(text) : text
  return withHeaders ? { data, headers: response.headers, status: response.status } : data
}

function sessionCookie(headers) {
  const cookie = headers.getSetCookie().find(value => value.startsWith('stockify_session='))
  assert.ok(cookie?.split(';')[0].length > 'stockify_session='.length, 'Expected a Stockify session cookie')
  assert.ok(/;\s*HttpOnly\b/i.test(cookie), 'Expected the session cookie to be HttpOnly')
  assert.ok(/;\s*SameSite=(Lax|Strict)\b/i.test(cookie), 'Expected SameSite session isolation')
  return cookie.split(';')[0]
}

function assertDecimals(value, expected) {
  for (const [field, decimal] of Object.entries(expected)) {
    const actual = value[field]
    assert.equal(typeof actual, 'string', `${field} must be a decimal string`)
    assert.match(actual, /^-?\d+(?:\.\d+)?$/, field)
    const normalized = actual.includes('.') ? actual.replace(/0+$/, '').replace(/\.$/, '') : actual
    assert.equal(normalized, decimal, field)
  }
}

const suffix = randomUUID()
const portfolioId = `smoke-${suffix}`
const instrumentId = `smoke-stock-${suffix}`
const portfolioPath = `/api/v1/portfolios/${portfolioId}`
const transactionsPath = `${portfolioPath}/transactions`
const importsPath = `${portfolioPath}/imports`
const pricesPath = `/api/v1/instruments/${instrumentId}/prices`
const fundamentalsPath = `/api/v1/instruments/${instrumentId}/fundamentals`
const marketDataPath = '/api/v1/admin/market-data'
const metricsPath = '/api/v1/admin/metrics'
const watchlistPath = `${portfolioPath}/watchlist`
const summaryPath = `${portfolioPath}/summary?asOf=2024-12-31`

const readiness = await request('/q/health/ready')
assert.equal(readiness.status, 'UP')
await request('/api/v1/users/me', { status: 401, session: null })
await request(portfolioCollection, { status: 401, session: null })
await request(transactionsPath, { status: 401, session: null })
await request(marketDataPath, { status: 401, session: null })
await request(marketDataPath + '/runs', { status: 401, session: null })
await request(metricsPath, { status: 401, session: null })

const existingAdmin = await request('/api/v1/sessions', {
  method: 'POST', body: credentials, status: [201, 401], session: null, withHeaders: true,
})
const createdAdmin = existingAdmin.status === 401
const adminAuthentication = createdAdmin
  ? await request('/api/v1/registrations', {
    method: 'POST', body: credentials, status: 201, session: null, withHeaders: true,
  })
  : existingAdmin
assert.equal(adminAuthentication.data.role, 'ADMIN')
adminSession = sessionCookie(adminAuthentication.headers)
assert.deepEqual(await request('/api/v1/users/me'), adminAuthentication.data)
if (createdAdmin) {
  const { portfolioId: homeId } = adminAuthentication.data
  assert.match(homeId, /^depot-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/)
  const homePath = `${portfolioCollection}/${homeId}`
  const home = await request(homePath)
  assert.equal(home.id, homeId)
  assert.deepEqual((await request(portfolioCollection)).map(({ id }) => id), [homeId])
  assert.equal((await request(`${homePath}/transactions`)).total, 0)
  assert.deepEqual(await request(`${homePath}/watchlist`), [])
  assertDecimals(await request(`${homePath}/summary`), { cash: '0', totalValue: '0' })
  console.log('The first administrator receives an empty portfolio')
}
console.log('Anonymous access denied and administrator session established')

const portfolio = await request('/api/v1/portfolios', {
  method: 'POST', status: 201,
  body: { id: portfolioId, name: `Smoke test ${suffix}`, baseCurrency: 'EUR' },
})
assert.equal(portfolio.id, portfolioId)
assert.equal(portfolio.baseCurrency, 'EUR')
assert.deepEqual(await request(portfolioPath), portfolio)
console.log(`Readiness and portfolio creation passed (${portfolioId})`)

const importBody = {
  filename: 'synthetic-trade-republic.csv',
  source: 'TRADE_REPUBLIC',
  instruments: [{ id: instrumentId, symbol: 'SMOKE', name: `Smoke test stock ${suffix}`, kind: 'STOCK', currency: 'EUR' }],
  transactions: [
    { type: 'DEPOSIT', date: '2024-01-02', amount: '1000' },
    { type: 'BUY', date: '2024-01-05', instrumentId, amount: '100', fee: '1', quantity: '10', unitPrice: '10' },
    { type: 'BUY', date: '2024-02-05', instrumentId, amount: '100', fee: '2', quantity: '5', unitPrice: '20' },
    { type: 'SELL', date: '2024-03-05', instrumentId, amount: '360', fee: '1', quantity: '12', unitPrice: '30' },
    { type: 'DIVIDEND', date: '2024-05-05', instrumentId, amount: '10' },
    { type: 'TAX', date: '2024-05-05', instrumentId, amount: '3' },
  ].map((booking, index) => ({ ...booking, currency: 'EUR', externalReference: `smoke:${suffix}:${index}` })),
}

const bookingCount = importBody.transactions.length
const importRequest = { method: 'POST', body: importBody }
const deferredRequest = { method: 'POST', body: { ...importBody, transactions: importBody.transactions.filter(row => row.instrumentId) } }
const uploaded = await request(portfolioPath + '/uploads?filename=' + encodeURIComponent(importBody.filename), {
  method: 'POST', status: 201, body: Buffer.from('synthetic,original\r\n', 'utf8'),
})
assert.equal((await request(importsPath))[0].status, 'UPLOADED')
assert.equal((await request(importsPath + '/' + uploaded.id)).status, 'UPLOADED')
deferredRequest.body.uploadId = uploaded.id
const deferred = await request(importsPath, deferredRequest)
assert.equal(deferred.batchId, uploaded.id)
assert.equal(deferred.pendingId, uploaded.id)
assert.equal(deferred.pending, bookingCount - 1)
assert.deepEqual(await request(portfolioPath + '/pending-imports'), [
  { id: uploaded.id, filename: importBody.filename, bookings: bookingCount - 1, matched: 0, unresolved: 1 },
])
await request(importsPath, { ...deferredRequest, status: 409 })
assert.equal((await request(transactionsPath)).total, 0)
const catalogPath = '/api/v1/catalog/instruments/' + instrumentId
await request('/api/v1/catalog/instruments', { method: 'POST', status: 201, body: {
  instrument: importBody.instruments[0], issuer: 'Smoke issuer ' + suffix, industry: 'Test', secCik: '123',
  description: 'Shared profile', providerSymbol: 'SMOKE.US', quoteCurrency: 'EUR', syncEnabled: false,
} })
assert.equal((await request(catalogPath)).secCik, '0000000123')
assert.deepEqual(await request(portfolioPath + '/pending-imports'), [
  { id: uploaded.id, filename: importBody.filename, bookings: bookingCount - 1, matched: 1, unresolved: 0 },
])
const cikOnlyStock = { id: `cik-only-${suffix}`, symbol: 'CIKONLY', name: `Stock with CIK only ${suffix}`, kind: 'STOCK', currency: 'USD' }
const cikOnlyPath = '/api/v1/catalog/instruments/' + cikOnlyStock.id
await request('/api/v1/catalog/instruments', { method: 'POST', status: 201, body: { instrument: cikOnlyStock } })
await request(cikOnlyPath, { method: 'PUT', status: 204, body: { instrument: cikOnlyStock, secCik: '456' } })
const cikOnlyProfile = await request(cikOnlyPath)
assert.equal(cikOnlyProfile.issuer, cikOnlyStock.name)
assert.equal(cikOnlyProfile.secCik, '0000000456')
await request(cikOnlyPath, { method: 'PUT', status: 409, body: { ...cikOnlyProfile, secCik: '123' } })
assert.equal((await request(cikOnlyPath)).secCik, '0000000456')
await request(cikOnlyPath, { method: 'PUT', status: 204, body: {
  instrument: { ...cikOnlyStock, name: `Renamed ${cikOnlyStock.name}` }, issuer: '', secCik: '456',
} })
assert.equal((await request(cikOnlyPath)).issuer, cikOnlyStock.name)
await request(catalogPath + '/valuations', { method: 'POST', status: 204, body: { date: '2024-06-03', source: 'MANUAL', peTtm: '14.5' } })
const preview = await request(portfolioPath + '/import-previews', importRequest)
assert.deepEqual(preview, { added: bookingCount, duplicates: 0, conflicts: 0, batchId: null, conflictReferences: [], differences: [], pending: 0, pendingId: null })
assert.equal((await request(transactionsPath)).total, 0)
assert.equal((await request(importsPath))[0].status, 'PENDING')

const commits = await Promise.all([request(importsPath, importRequest), request(importsPath, importRequest)])
const [initial, repeated] = commits.sort((first, second) => second.added - first.added)
assert.equal(initial.added, bookingCount)
assert.equal(initial.duplicates, 0)
assert.equal(repeated.added, 0)
assert.equal(repeated.duplicates, bookingCount)
assert.ok(initial.batchId && repeated.batchId && initial.batchId !== repeated.batchId)
for (const commit of commits) {
  assert.equal(commit.conflicts, 0)
  assert.deepEqual(commit.conflictReferences, [])
}
const batches = await request(importsPath)
assert.deepEqual(new Set(batches.map(batch => batch.id)), new Set([uploaded.id, ...commits.map(commit => commit.batchId)]))
const resumed = await request(importsPath + '/' + deferred.pendingId + '/attempts', { method: 'POST' })
assert.equal(resumed.duplicates, bookingCount - 1)
assert.equal(resumed.batchId, uploaded.id)
const archived = (await request(importsPath)).find(batch => batch.id === uploaded.id)
assert.ok(archived.hasOriginal)
assert.equal(archived.status, 'COMPLETED')
assert.deepEqual(await request(portfolioPath + '/pending-imports'), [])
const ledger = await request(transactionsPath)
assert.equal(ledger.total, bookingCount)
assertDecimals(ledger, { netAmount: '1163' })
assert.equal(ledger.items.length, bookingCount)
assert.deepEqual(new Set(ledger.items.map(item => item.externalReference)), new Set(importBody.transactions.map(item => item.externalReference)))
const overview = await request(transactionsPath + '/overview')
assert.equal(overview.total, bookingCount)
assert.deepEqual(overview.instrumentIds, [instrumentId])
assert.deepEqual(overview.years, [2024])
assert.equal(overview.firstBookingDate, '2024-01-02')
assertDecimals(overview, { buys: '200', sales: '360', income: '10' })
const filteredBuys = await request(transactionsPath + '?type=BUY&newestFirst=true&q=smoke&limit=1')
assert.equal(filteredBuys.total, 2)
assertDecimals(filteredBuys, { netAmount: '-203' })
assert.deepEqual(filteredBuys.items.map(row => row.date), ['2024-02-05'])
const secondBuy = await request(transactionsPath + '?type=BUY&newestFirst=true&q=Kauf&limit=1&offset=1')
assertDecimals(secondBuy, { netAmount: '-203' })
assertDecimals(await request(transactionsPath + '?type=BUY&offset=2'), { netAmount: '-203' })
assertDecimals(await request(transactionsPath + '?type=INTEREST'), { netAmount: '0' })
assert.deepEqual(secondBuy.items.map(row => row.date), ['2024-01-05'])
const lookup = await request('/api/v1/instruments/lookup', { method: 'POST', body: [instrumentId, instrumentId] })
assert.deepEqual(lookup.map(row => row.id), [instrumentId])
assert.equal(lookup[0].dailyChangePct, null)
console.log('Import preview, concurrent repeated commits, pagination and lookup passed')

const priceUpdate = await request(pricesPath, {
  method: 'POST',
  body: { source: 'MANUAL', currency: 'EUR', prices: [{ date: '2024-06-03', close: '25' }, { date: '2025-01-02', close: '99' }] },
})
assert.equal(priceUpdate.upserted, 2)
assertDecimals(await request('/api/v1/instruments/' + instrumentId), { dailyChangePct: '296' })
const prices = await request(`${pricesPath}?to=2024-12-31&currency=EUR`)
assert.equal(prices.total, 1)
assert.equal(prices.items[0].date, '2024-06-03')
assertDecimals(prices.items[0], { close: '25' })
assert.equal(prices.items[0].recordedAt, null)

const timedDate = '2025-01-02'
const timedPriceQuery = `${pricesPath}?from=${timedDate}&to=${timedDate}&currency=EUR&source=MANUAL`
const timedPriceBody = (close, recordedAt, source = 'MANUAL') => ({
  source, currency: 'EUR', prices: [{ date: timedDate, close, recordedAt }],
})
for (const [close, inputTime, utcTime] of [
  ['100', '2025-01-02T00:15:00+01:00', '2025-01-01T23:15:00Z'],
  ['101', '2025-01-02T18:20:00+01:00', '2025-01-02T17:20:00Z'],
]) {
  assert.equal((await request(pricesPath, { method: 'POST', body: timedPriceBody(close, inputTime) })).upserted, 1)
  const updated = await request(timedPriceQuery)
  assert.equal(updated.total, 1)
  assert.equal(updated.items[0].date, timedDate)
  assert.equal(updated.items[0].recordedAt, utcTime)
  assertDecimals(updated.items[0], { close })
}
await request(pricesPath, { method: 'POST', body: timedPriceBody('103', '2025-01-03T00:15:00+01:00'), status: 400 })
await request(pricesPath, { method: 'POST', body: timedPriceBody('103', '2025-01-02T18:20:00+01:00', 'EODHD.TEST.US'), status: 400 })
assert.equal((await request(timedPriceQuery)).items[0].close, '101')
console.log('Manual price timestamp normalization, validation and replacement passed')

await request(pricesPath, {
  method: 'POST',
  body: { source: 'EODHD.TEST.US', currency: 'EUR', prices: [{ date: '2024-06-03', close: '27' }] },
})
const summary = await request(summaryPath)
assert.equal(summary.currency, 'EUR')
assert.equal(summary.asOf, '2024-12-31')
assert.equal(summary.valuationComplete, true)
assert.equal(summary.realizedProfitComplete, true)
assertDecimals(summary, {
  cash: '1163', marketValue: '75', totalValue: '1238', netContributions: '1000',
  realizedProfit: '217.2', unrealizedProfit: '13.8', dividends: '10', taxPaid: '3', fees: '4',
})
assert.ok(summary.warnings.some(warning => warning.code === 'STALE_MARKET_PRICE' && warning.instrumentId === instrumentId))
const dividendId = ledger.items.find(item => item.type === 'DIVIDEND').id
assertDecimals(summary.assetResults[0].dividendQuantities, { [dividendId]: '3' })
assert.equal(summary.positions.length, 1)
const [position] = summary.positions
assert.equal(position.instrumentId, instrumentId)
assertDecimals(position, { quantity: '3', costBasis: '61.2', realizedProfit: '217.2', unrealizedProfit: '13.8' })
assert.equal(position.valuation.date, '2024-06-03')
assert.equal(position.valuation.kind, 'MARKET')
assert.equal(position.valuation.source, 'MANUAL')
assertDecimals(position.valuation, { price: '25' })
console.log('Persisted price history and FIFO portfolio summary passed')

const annualFundamentals = {
  periodEnd: '2024-12-31', fiscalYear: 2024, fiscalPeriod: 'FY', currency: 'USD',
  revenue: '12500.75', netIncome: '-125.85', eps: '-0.123456789012345678', bookValuePerShare: '16', dividendPerShare: '1.2',
}
assert.equal((await request(fundamentalsPath, {
  method: 'POST', body: { source: 'MANUAL', expectedRevision: '0', periods: [annualFundamentals] },
})).upserted, 1)
const fundamentals = await request(`${fundamentalsPath}?from=2024-01-01&to=2024-12-31&currency=USD&source=MANUAL`)
assert.equal(fundamentals.total, 1)
assert.equal(fundamentals.items[0].fiscalPeriod, 'FY')
assert.equal(fundamentals.items[0].source, 'MANUAL')
assertDecimals(fundamentals.items[0], { revenue: '12500.75', netIncome: '-125.85', eps: '-0.123456789012345678' })
assert.equal((await request(`${fundamentalsPath}?currency=EUR`)).total, 0)
const bookReport = { fiscalYear: 2024, fiscalPeriod: 'Q2', periodEnd: '2024-06-04', currency: 'EUR', bookValuePerShare: '10' }
await request(fundamentalsPath, { method: 'POST', body: { source: 'MANUAL', expectedRevision: 0, periods: [bookReport] } })
const bookQuarter = await request(fundamentalsPath + '?currency=EUR&source=MANUAL')
assert.equal(bookQuarter.total, 1)
assertDecimals(bookQuarter.items[0], { bookValuePerShare: '10', periodEndClose: '25' })
assert.equal(bookQuarter.items[0].yearEndPe, null)

const reportedRatios = { priceBook: '2.25', pe: '15', dividendYield: '0', operatingMargin: '-8.5',
  netMargin: '-4.25', freeCashFlowMargin: '3', revenueGrowth: '-2' }
const ratioPeriod = { fiscalYear: 2022, fiscalPeriod: 'FY', periodEnd: '2022-12-31', currency: 'USD' }
const ratioBatch = { source: 'MANUAL', expectedRevision: 0, periods: [{ ...ratioPeriod, ...reportedRatios }] }
await request(fundamentalsPath, { method: 'POST', body: ratioBatch })
const ratioQuery = fundamentalsPath + '?source=MANUAL&currency=USD&to=2022-12-31'
const ratios = (await request(ratioQuery)).items[0]
assertDecimals(ratios, reportedRatios)
await request(fundamentalsPath, { method: 'POST', body: ratioBatch, status: 409 })
await request(fundamentalsPath, { method: 'POST', body: { source: 'MANUAL', periods: ratioBatch.periods }, status: 400 })
await request(fundamentalsPath, { method: 'POST', body: {
  ...ratioBatch, scope: 'SHARE', expectedRevision: ratios.shareRevision, periods: [{ ...ratioPeriod, priceBook: '3.5' }],
} })
const revisedRatios = (await request(ratioQuery)).items[0]
assertDecimals(revisedRatios, { priceBook: '3.5' })
assert.equal(revisedRatios.dividendYield, null)
const priorAnnual = { ...annualFundamentals, fiscalYear: 2023, periodEnd: '2023-09-30' }
const source = 'EODHD.TEST'
for (const period of [priorAnnual, annualFundamentals]) {
  await request(fundamentalsPath, { method: 'POST', body: { source, expectedRevision: 0, periods: [period] } })
}
const original = (await request(fundamentalsPath + '?source=EODHD.TEST&currency=USD')).items[0]
const correction = { source, scope: 'SHARE', expectedRevision: original.shareRevision, periods: [{ ...priorAnnual, eps: '2.75' }] }
await request(fundamentalsPath, { method: 'POST', body: correction })
const edited = await request(fundamentalsPath + '?source=EODHD.TEST&currency=USD')
assert.equal(edited.total, 2)
assert.equal(edited.items[0].periodEnd, '2023-09-30')
assertDecimals(edited.items[0], { eps: '2.75', revenue: '12500.75', bookValuePerShare: '16', dividendPerShare: '1.2' })
assertDecimals(edited.items[1], { eps: annualFundamentals.eps })
const importSelection = { previewId: 'expired', periods: [{ fiscalYear: 2024, fiscalPeriod: 'FY', currency: 'USD' }] }
await request(fundamentalsPath + '/imports', { method: 'POST', body: importSelection, status: 409 })
const history = await request(marketDataPath + '/runs?limit=1')
assert.ok(Array.isArray(history) && history.length <= 1)
if (history.length) {
  const latest = await request(marketDataPath + '/runs/' + history[0].id)
  assert.equal(latest.id, history[0].id)
  assert.equal(latest.instrumentIds.length, history[0].total)
  if (history[0].state !== 'RUNNING') {
    assert.equal(latest.outcomes.length, history[0].completed)
    assert.equal(latest.outcomes.filter(item => item.state === 'FAILED').length, history[0].failed)
  }
}
for (const limit of [0, 101]) await request(marketDataPath + '/runs?limit=' + limit, { status: 400 })
const metrics = await request(metricsPath, { contentType: 'text/plain' })
assert.match(metrics, /^stockify_http_requests_total\{target="api",status="2xx"\} [1-9]\d*$/m)
assert.match(metrics, /^stockify_sync_pending_items \d+$/m)
assert.doesNotMatch(metrics, /api_token|instrument_id|@|https?:\/\//i)
const dataOverview = await request(marketDataPath)
assert.ok(metrics.includes('stockify_eodhd_daily_credits_limit ' + dataOverview.eodhd.dailyCalls + '\n'))
const dataStock = dataOverview.instruments.find(row => row.instrument.id === instrumentId)
assert.deepEqual(dataStock.availableModes, ['PRICES', 'SEC_REPORTS', 'EODHD_REPORTS'])
assert.equal(dataStock.instrument.secCik, '0000000123')
assert.equal(dataStock.instrument.providerSymbol, 'SMOKE.US')
assert.equal(dataStock.instrument.scheduled, false)
assert.equal(dataStock.instrument.latestProviderQuote, null)
assert.equal(dataStock.instrument.latestQuote.source, 'MANUAL')
assert.equal(dataStock.instrument.latestAnnualReport, '2024-12-31')
assert.equal(dataStock.instrument.latestQuarterlyReport, '2024-06-04')
assert.equal(dataOverview.eodhd.pricesCost, 1)
assert.equal(dataOverview.eodhd.fundamentalsCost, 10)
await request(marketDataPath + '/runs', { method: 'POST', body: { mode: 'PRICES', instrumentIds: [] }, status: 400 })
console.log('Fiscal periods, currency filtering and exact fundamentals passed')

const report = await request(`${portfolioPath}/reports/2024`)
assert.equal(report.year, 2024)
assert.equal(report.through, '2024-12-31')
assert.equal(report.completeYear, true)
assert.equal(report.realizedProfitComplete, true)
assertDecimals(report, { openingCash: '0', closingCash: '1163' })
assertDecimals(report.totals, { netCashChange: '1163', realizedProfit: '217.2', dividends: '10', taxPaid: '3', fees: '4' })
assert.equal(report.totals.transactionCount, bookingCount)
assert.equal(report.totals.tradeCount, 3)
assert.equal(report.months.length, 12)
assert.equal(report.months[2].month, 3)
assertDecimals(report.months[2].totals, { realizedProfit: '217.2', netCashChange: '359' })
assert.equal(report.realizedTrades.length, 1)
assert.equal(report.realizedTrades[0].transactionId, ledger.items.find(item => item.type === 'SELL').id)
assertDecimals(report.realizedTrades[0], { quantity: '12', proceeds: '359', cost: '141.8', profit: '217.2' })
console.log('Annual report and monthly FIFO realization passed')

const manualBody = { type: 'INTEREST', date: '2024-12-30', amount: '2.50', currency: 'EUR' }
const invalid = await request(transactionsPath, {
  method: 'POST', status: 400, contentType: 'application/problem+json',
  body: { ...manualBody, amount: '100000000000000000000' },
})
assert.equal(invalid.status, 400)
assert.equal(invalid.type, 'about:blank')
assert.equal(invalid.instance, transactionsPath)
assert.match(invalid.detail, /precision/i)
console.log('Invalid decimal problem response passed')

assert.deepEqual(await request(watchlistPath), [])
for (const method of ['PUT', 'PUT']) await request(`${watchlistPath}/${instrumentId}`, { method, status: 204 })
assert.deepEqual(await request(watchlistPath), [instrumentId])
await request(`${watchlistPath}/${instrumentId}`, { method: 'DELETE', status: 204 })
assert.deepEqual(await request(watchlistPath), [])
console.log('Idempotent watchlist additions and removal passed')

const manual = await request(transactionsPath, { method: 'POST', status: 201, body: manualBody })
assert.equal(manual.source, 'MANUAL')
assertDecimals(manual, { amount: '2.5' })
const transactionPath = `${transactionsPath}/${manual.id}`
assert.deepEqual(await request(transactionPath), manual)
assertDecimals(await request(summaryPath), { cash: '1165.5', interest: '2.5' })
await request(transactionPath + '/cancellations', { method: 'POST', status: 204, body: {} })
const missing = await request(transactionPath, { status: 404, contentType: 'application/problem+json' })
assert.equal(missing.status, 404)
assert.equal((await request(transactionsPath)).total, bookingCount)
assertDecimals(await request(summaryPath), { cash: '1163', interest: '0' })
const duplicate = await request(transactionsPath, { method: 'POST', status: 201, body: manualBody })
const voidPath = transactionsPath + '/' + duplicate.id + '/cancellations'
await request(voidPath, { method: 'POST', status: 400, body: { reason: 'E'.repeat(501) } })
await request(voidPath, { method: 'POST', status: 204, body: { reason: 'Synthetic duplicate' } })
assertDecimals(await request(summaryPath), { cash: '1163', interest: '0' })
console.log('Manual booking and void passed')

const existingBuy = importBody.transactions[1]
const conflictingTrade = { ...existingBuy, amount: '101' }
const attachedTax = {
  type: 'TAX', date: conflictingTrade.date, amount: '1', currency: 'EUR', instrumentId,
  externalReference: `${conflictingTrade.externalReference}:tax`,
}
const newDeposit = { ...importBody.transactions[0], amount: '5', externalReference: `smoke:${suffix}:overlap` }
const overlap = { ...importBody, transactions: [conflictingTrade, attachedTax, newDeposit] }
const overlapResult = await request(importsPath, { method: 'POST', body: overlap })
assert.equal(overlapResult.added, 1)
assert.equal(overlapResult.conflicts, 2)
assert.equal(overlapResult.differences.length, 1)
assert.equal(overlapResult.differences[0].inputIndex, 0)
assertDecimals(overlapResult.differences[0].previous, { amount: '100' })
assertDecimals(overlapResult.differences[0].incoming, { amount: '101' })
assert.deepEqual(overlapResult.conflictReferences, [conflictingTrade.externalReference])
assert.equal((await request(transactionsPath)).total, bookingCount + 1)
assert.equal((await request(`${transactionsPath}?type=TAX`)).total, 1)
console.log('Overlapping import quarantined the conflicting trade and its tax booking')

const roundTripPortfolioId = `smoke-roundtrip-${suffix}`
const roundTripPath = `/api/v1/portfolios/${roundTripPortfolioId}`
await request('/api/v1/portfolios', {
  method: 'POST', status: 201,
  body: { id: roundTripPortfolioId, name: `CSV round-trip ${suffix}`, baseCurrency: 'EUR' },
})
const roundTripImports = `${roundTripPath}/imports`
const roundTripTransactions = `${roundTripPath}/transactions`
const roundTripDate = '2024-03-08'
const brokerReference = `tr:default:${suffix}`
const nativeBooking = { date: roundTripDate, type: 'DEPOSIT', amount: '15', currency: 'EUR', externalReference: brokerReference }
const nativeTax = { ...nativeBooking, type: 'TAX', amount: '1', externalReference: `${brokerReference}:tax` }
assert.equal((await request(roundTripImports, {
  method: 'POST', body: { filename: 'synthetic-native.csv', source: 'TRADE_REPUBLIC', transactions: [nativeBooking, nativeTax] },
})).added, 2)

const preciseAmount = '23.000000000000000001'
const note = 'Erste Zeile\nZweite\tZeile'
const preciseManual = await request(roundTripTransactions, {
  method: 'POST', status: 201,
  body: { date: roundTripDate, type: 'DEPOSIT', amount: preciseAmount, currency: 'EUR', note },
})
assertDecimals(preciseManual, { amount: preciseAmount })
assert.equal(preciseManual.note, note)
const originalBookings = (await request(roundTripTransactions)).items
const exportedRows = originalBookings.map(({ id, type, date, timestamp, amount, fee, currency, note, externalReference }) =>
  ({ existingEntryId: id, date, timestamp, type, amount, fee, currency, note, externalReference }))
const mixedExport = { filename: 'synthetic-mixed-export.csv', source: 'CSV', transactions: exportedRows }
const mixedPreview = await request(`${roundTripPath}/import-previews`, { method: 'POST', body: mixedExport })
assert.deepEqual([mixedPreview.added, mixedPreview.duplicates, mixedPreview.conflicts], [0, 3, 0])
const mixedCommit = await request(roundTripImports, { method: 'POST', body: mixedExport })
assert.deepEqual([mixedCommit.added, mixedCommit.duplicates, mixedCommit.conflicts], [0, 3, 0])

const brokerRows = { ...mixedExport, transactions: [nativeBooking, nativeTax] }
const brokerPreview = await request(`${roundTripPath}/import-previews`, { method: 'POST', body: brokerRows })
assert.deepEqual([brokerPreview.added, brokerPreview.duplicates, brokerPreview.conflicts], [0, 2, 0])

const changedExport = {
  ...mixedExport,
  transactions: exportedRows.map(row => row.existingEntryId === preciseManual.id
    ? { ...row, amount: '23.000000000000000002' } : row),
}
const changedCommit = await request(roundTripImports, { method: 'POST', body: changedExport })
assert.deepEqual([changedCommit.added, changedCommit.duplicates, changedCommit.conflicts], [0, 2, 1])
assert.deepEqual((await request(roundTripTransactions)).items, originalBookings)
console.log('Mixed CSV round-trip, broker references, exact amounts and multiline notes passed')

const csvBatch = transactions => ({ method: 'POST', body: { source: 'CSV', filename: 'exact.csv', transactions } })
const exactRows = [
  { ...nativeBooking, amount: '1.000000000000000001', externalReference: 'csv:sha256:' + 'b'.repeat(64) + ':1' },
  { ...nativeBooking, amount: '1.000000000000000002', externalReference: 'csv:sha256:' + 'c'.repeat(64) + ':1' },
]
assert.equal((await request(roundTripImports, csvBatch(exactRows.slice(0, 1)))).added, 1)
const overlapping = await request(roundTripImports, csvBatch(exactRows))
assert.deepEqual([overlapping.added, overlapping.duplicates, overlapping.conflicts], [1, 1, 0])
const replayed = await request(roundTripImports, csvBatch(exactRows.toReversed()))
assert.deepEqual([replayed.added, replayed.duplicates, replayed.conflicts], [0, 2, 0])

const daily = await request(`${portfolioPath}/history?from=2024-06-03&to=2024-06-09`)
assert.equal(daily.points.length, 7)
assert.equal(daily.points[0].complete, true)
assertDecimals(daily.points[0], { cash: '1168', netContributions: '1005', marketValue: '75', value: '1243', returnPct: '0' })
assert.ok(daily.points.every(point => point.complete))
assertDecimals(daily.points[5], { cash: '1168', netContributions: '1005', value: '1243', marketValue: '75' })
assertDecimals(daily.points[6], { returnPct: '0', drawdownPct: '0' })
assert.ok(daily.warnings.some(warning => warning.code === 'STALE_MARKET_PRICE' && warning.date === '2024-06-08'))
assert.equal(daily.statistics.incompleteDays, 0)
assertDecimals(daily.statistics, { openingValue: '1243', closingValue: '1243', netFlows: '0', returnPct: '0' })

const oldClose = await request(`${portfolioPath}/history?from=2024-06-20&to=2024-06-21`)
assert.ok(oldClose.points.every(point => point.complete))
assertDecimals(oldClose.points[0], { marketValue: '75', returnPct: '0' })
assert.ok(oldClose.warnings.some(warning => warning.code === 'STALE_MARKET_PRICE' && warning.date === '2024-06-20'))

const incompleteId = `partial-${suffix}`
const incompletePath = `/api/v1/portfolios/${incompleteId}`
await request('/api/v1/portfolios', { method: 'POST', status: 201, body: { id: incompleteId, name: 'Incomplete history', baseCurrency: 'EUR' } })
await request(`${incompletePath}/imports`, {
  method: 'POST', body: { source: 'TRADE_REPUBLIC', filename: 'synthetic-partial.csv', transactions: [
    { type: 'SELL', date: '2024-06-03', instrumentId, amount: '200', quantity: '2', unitPrice: '100', externalReference: `tr:partial:${suffix}-1` },
    { type: 'BUY', date: '2024-06-04', instrumentId, amount: '120', quantity: '2', unitPrice: '60', externalReference: `tr:partial:${suffix}-2` },
  ] },
})
const incomplete = await request(`${incompletePath}/summary?asOf=2024-06-04`)
assert.equal(incomplete.valuationComplete, false)
assert.equal(incomplete.realizedProfitComplete, false)
assert.equal(incomplete.totalValue, null)
assertDecimals(incomplete, { realizedProfit: '0', cash: '80' })
assertDecimals(incomplete.positions[0], { quantity: '2' })
assert.equal(incomplete.positions[0].costBasis, null)
assert.deepEqual(incomplete.assetResults[0].openLots, [])
assert.deepEqual(incomplete.realizedTrades, [])
console.log('Carried market prices and incomplete opening positions passed')

const secondCredentials = {
  email: `stockify-smoke-${suffix}@example.test`,
  password: randomBytes(24).toString('base64url'),
}
const secondAuthentication = await request('/api/v1/registrations', {
  method: 'POST', body: secondCredentials, status: 201, session: null, withHeaders: true,
})
assert.equal(new URL(secondAuthentication.headers.get('location')).pathname, '/api/v1/users/me')
const member = secondAuthentication.data
const memberSession = sessionCookie(secondAuthentication.headers)
assert.equal(member.role, 'USER')
assert.notEqual(member.id, adminAuthentication.data.id)
assert.notEqual(member.portfolioId, adminAuthentication.data.portfolioId)
assert.deepEqual(await request('/api/v1/users/me', { session: memberSession }), member)
for (const [path, body] of [
  ['/catalog/exchange/export/zip', { ids: [] }],
  ['/catalog/exchange/export/csv', { ids: [], parts: ['PRICES'] }],
  ['/catalog/exchange/import/zip', Buffer.from('fake')],
  ['/catalog/exchange/import/csv?preview=true', Buffer.from('fake')],
]) {
  await request('/api/v1' + path, { method: 'POST', session: memberSession, status: 403, body })
}
await request('/api/v1/catalog/exchange/templates.zip', { session: memberSession, status: 403 })
const memberPath = `${portfolioCollection}/${member.portfolioId}`
const memberTransactions = `${memberPath}/transactions`
assert.deepEqual((await request(portfolioCollection, { session: memberSession })).map(item => item.id), [member.portfolioId])
assert.ok(!(await request(portfolioCollection)).some(item => item.id === member.portfolioId), 'An admin must also see only their own portfolios')
assert.equal((await request(memberTransactions, { session: memberSession })).total, 0)

const denied = [403, 404]
await Promise.all([
  request(memberTransactions, { status: denied }),
  ...[portfolioPath, transactionsPath, transactionPath, importsPath, summaryPath, `${portfolioPath}/reports`,
    `${portfolioPath}/reports/2024`, `${portfolioPath}/history?from=2024-06-03&to=2024-06-09`,
    watchlistPath,
  ].map(path => request(path, { status: denied, session: memberSession })),
  request(transactionsPath, { method: 'POST', body: manualBody, status: denied, session: memberSession }),
  request(`${watchlistPath}/${instrumentId}`, { method: 'PUT', status: denied, session: memberSession }),
])

const memberDeposit = { type: 'DEPOSIT', date: '2024-06-01', amount: '17', currency: 'EUR' }
await request(memberTransactions, { method: 'POST', body: memberDeposit, status: 403, session: memberSession, csrf: false })
const savedDeposit = await request(memberTransactions, { method: 'POST', body: memberDeposit, status: 201, session: memberSession })
await request(`${memberTransactions}/${savedDeposit.id}/cancellations`, { method: 'POST', body: {}, status: denied })
await request(memberTransactions, {
  method: 'POST', status: 201, session: memberSession,
  body: { type: 'BUY', date: '2024-06-01', amount: '5', quantity: '1', unitPrice: '5', currency: 'EUR', instrumentId },
})
await request(`${memberPath}/watchlist/${instrumentId}`, { method: 'PUT', status: 204, session: memberSession })
assert.deepEqual(await request(`${memberPath}/watchlist`, { session: memberSession }), [instrumentId])
await request('/api/v1/catalog/exchange/export/zip', { method: 'POST', body: { ids: [] }, session: memberSession, status: 403 })
assert.deepEqual(await request(watchlistPath), [])
assert.equal((await request(transactionsPath)).total, bookingCount + 1)

// A regular member can manage multiple independent portfolios, including an empty one.
const extraId = 'extra-' + suffix
const extraPath = portfolioCollection + '/' + extraId
const extra = await request(portfolioCollection, {
  method: 'POST', session: memberSession, status: 201,
  body: { id: extraId, name: 'Sparplan', baseCurrency: 'USD' },
})
assert.deepEqual(new Set((await request(portfolioCollection, { session: memberSession })).map(p => p.id)),
  new Set([member.portfolioId, extraId]))
const rename = { method: 'PUT', body: { name: '  Sparpläne  ' } }
await request(extraPath, { ...rename, status: 404 })
await request(extraPath, { method: 'DELETE', status: 404 })
await request(extraPath, { ...rename, session: memberSession, body: { name: '  ' }, status: 400 })
assert.deepEqual(await request(extraPath, { ...rename, session: memberSession }), { ...extra, name: 'Sparpläne' })
const switchMember = portfolioId => request('/api/v1/users/me/portfolio', {
  method: 'PUT', body: { portfolioId, displayCurrency: null }, status: 204, session: memberSession,
})
await switchMember(extraId)
assert.equal((await request('/api/v1/users/me', { session: memberSession })).portfolioId, extraId)
assert.equal((await request('/api/v1/users/me/portfolio', { session: memberSession })).name, 'Sparpläne')
assert.equal((await request(extraPath + '/transactions', { session: memberSession })).total, 0)
assert.deepEqual(await request(extraPath + '/watchlist', { session: memberSession }), [])
await request(extraPath, { method: 'DELETE', status: 409, session: memberSession })
await request(memberPath, { method: 'DELETE', status: 409, session: memberSession })
await switchMember(member.portfolioId)
assert.equal((await request(memberTransactions, { session: memberSession })).total, 2)
await request(extraPath, { method: 'DELETE', status: 204, session: memberSession })
await request(extraPath, { status: 404, session: memberSession })

await request(fundamentalsPath, { method: 'POST', body: correction, status: 403, session: memberSession })
await request(fundamentalsPath, {
  method: 'POST', body: { source: 'MANUAL', expectedRevision: '0', periods: [annualFundamentals] }, status: 403, session: memberSession,
})
await request(fundamentalsPath + '/import-previews', {
  method: 'POST', body: { provider: 'SEC', cik: '320193' }, status: 403, session: memberSession,
})
await request(fundamentalsPath + '/imports', { method: 'POST', body: importSelection, status: 403, session: memberSession })
await request(marketDataPath, { status: 403, session: memberSession })
await request(marketDataPath + '/runs', { status: 403, session: memberSession })
await request(metricsPath, { status: 403, session: memberSession })
await request(marketDataPath + '/runs/' + randomUUID(), { status: 403, session: memberSession })
await request(marketDataPath + '/runs', { method: 'POST', body: { mode: 'PRICES', instrumentIds: [instrumentId] }, status: 403, session: memberSession })
await request('/api/v1/catalog/instruments', {
  method: 'POST', status: 403, session: memberSession,
  body: { instrument: { id: `smoke-denied-${suffix}`, symbol: 'DENIED', name: 'Blocked test instrument', kind: 'STOCK', currency: 'EUR' } },
})
await request(pricesPath, {
  method: 'POST', status: 403, session: memberSession,
  body: { source: 'QA.CHART', currency: 'EUR', prices: [{ date: '2024-06-03', close: '150' }] },
})
const scopedPriceQuery = `${pricesPath}?from=2024-06-03&to=2024-06-03&currency=EUR&source=MANUAL`
assert.equal((await request(catalogPath, { session: memberSession })).industry, 'Test')
assert.equal((await request(catalogPath + '/valuations', { session: memberSession }))[0].peTtm, '14.5')
assert.equal((await request(scopedPriceQuery, { session: memberSession })).total, 1)
await request(pricesPath, {
  method: 'POST', session: memberSession, status: 403,
  body: { source: 'MANUAL', currency: 'EUR', prices: [{ date: '2024-06-03', close: '79' }] },
})
assertDecimals((await request(scopedPriceQuery, { session: memberSession })).items[0], { close: '25' })
assertDecimals((await request(scopedPriceQuery)).items[0], { close: '25' })
assertDecimals(await request(`${memberPath}/summary?asOf=2024-06-04`, { session: memberSession }), { cash: '12', marketValue: '25' })
assertDecimals(await request(summaryPath), { marketValue: '75' })
await request(catalogPath + '/valuations', { method: 'POST', status: 204, body: { date: timedDate, source: 'MANUAL', peTtm: '11' } })
const comparison = await request(memberPath + '/stock-comparison?from=2024-06-03&to=' + timedDate + '&source=MANUAL', { session: memberSession })
assert.equal(comparison.length, 1)
assert.equal(comparison[0].instrumentId, instrumentId)
assertDecimals(comparison[0], { peBefore: '14.5', peAfter: '11', closeBefore: '25', closeAfter: '101' })
await request(catalogPath + '/valuations', { method: 'POST', status: 403, session: memberSession,
  body: { date: timedDate, source: 'MANUAL', peTtm: '20' } })
// Stable issuer identity, isolated component updates, stale revisions and source precedence.
const originalIssuer = await request(catalogPath)
assert.ok(originalIssuer.issuerId)
const otherClass = { ...importBody.instruments[0], id: 'class-b-' + suffix, symbol: 'CLASSB' }
const otherClassPath = '/api/v1/catalog/instruments/' + otherClass.id
await request('/api/v1/catalog/instruments', { method: 'POST', status: 201, body: {
  instrument: otherClass, issuer: 'Alternative spelling ' + suffix, secCik: originalIssuer.secCik,
} })
assert.equal((await request(otherClassPath)).issuerId, originalIssuer.issuerId)
await request(catalogPath, { method: 'PUT', status: 204, body: { ...originalIssuer, issuer: 'Renamed issuer ' + suffix } })
assert.equal((await request(otherClassPath)).issuer, 'Renamed issuer ' + suffix)
const otherReports = '/api/v1/instruments/' + otherClass.id + '/fundamentals'
const annualQuery = '?source=MANUAL&currency=USD&from=2024-12-31&to=2024-12-31'
const before = (await request(fundamentalsPath + annualQuery)).items[0]
const shareEdit = { source: 'MANUAL', scope: 'SHARE', expectedRevision: before.shareRevision,
  periods: [{ ...annualFundamentals, revenue: '999999', eps: '12' }] }
await request(fundamentalsPath, { method: 'POST', body: shareEdit })
await request(fundamentalsPath, { method: 'POST', body: shareEdit, status: 409 })
const after = (await request(fundamentalsPath + annualQuery)).items[0]
assert.equal(after.companyRevision, before.companyRevision)
assert.equal(after.eps, '12')
assert.equal((await request(otherReports + annualQuery)).items[0].revenue, before.revenue)
await request(fundamentalsPath + '/history?year=2024&period=FY&currency=USD&source=MANUAL', { session: memberSession, status: 403 })
const revisions = await request(fundamentalsPath + '/history?year=2024&period=FY&currency=USD&source=MANUAL')
assert.equal(revisions.filter(row => row.scope === 'SHARE').length, 2)
assert.equal(revisions.filter(row => row.scope === 'COMPANY').length, 1)
await request(fundamentalsPath, { method: 'POST', status: 409, body: {
  source: 'MANUAL', expectedRevision: 0, periods: [{ ...annualFundamentals, periodEnd: '2024-09-30' }],
} })
const preferredDate = '2025-02-01'
for (const [source, close] of [['EODHD.SMOKE.US', '100'], ['EODHD.SECOND.US', '102']]) {
  await request(pricesPath, { method: 'POST', body: { source, currency: 'EUR', prices: [{ date: preferredDate, close }] } })
}
const preferred = await request(pricesPath + '?currency=EUR&from=' + preferredDate + '&preferred=true')
assert.deepEqual(preferred.items.map(x => x.close), ['100'])
assertDecimals((await request(summaryPath.replace('2024-12-31', preferredDate))).positions[0].valuation, { price: '100' })
assert.equal((await request('/api/v1/instruments/' + instrumentId)).quoteSource, 'EODHD.SMOKE.US')
console.log('Issuer identity, class isolation, revision checks and consistent quote selection passed')
console.log('Roles, private ledger and watchlist, shared prices and portfolio P/E comparison passed')

await checkMarketEvents(request, assertDecimals, memberSession)
await checkPriceFeeds(request, memberSession, instrumentId)
await checkApi(request, { adminSession, memberSession, member, portfolioPath, instrumentId })
await checkImportMappings(request)

await request('/api/v1/sessions/current', { method: 'DELETE', status: 204, session: memberSession })
await request('/api/v1/users/me', { status: 401, session: memberSession })
await request(memberTransactions, { status: 401, session: memberSession })
const login = await request('/api/v1/sessions', {
  method: 'POST', body: secondCredentials, session: null, withHeaders: true, status: 201,
})
assert.equal(new URL(login.headers.get('location')).pathname, '/api/v1/sessions/current')
assert.deepEqual(login.data, member)
const newSession = sessionCookie(login.headers)
assert.equal(newSession === memberSession, false, 'Login must issue a new session token')
assert.deepEqual(await request('/api/v1/users/me', { session: newSession }), member)
assert.deepEqual(await request('/api/v1/sessions/current', { session: newSession }), member)
console.log('Logout revoked the session and login issued a new token')

const otherLogin = await request('/api/v1/sessions', {
  method: 'POST', body: secondCredentials, session: null, withHeaders: true, status: 201,
})
const otherSession = sessionCookie(otherLogin.headers)
const tokenPath = '/api/v1/users/me/access-tokens'
const key = await request(tokenPath, {
  method: 'POST', session: newSession, status: 201, body: { name: 'Password change', role: 'USER' },
})
const passwordPath = '/api/v1/users/me/password'
const change = { currentPassword: secondCredentials.password, newPassword: randomBytes(24).toString('base64url') }
const update = { method: 'PUT', session: newSession, body: change }
await request(passwordPath, { ...update, session: null, status: 401 })
await request(passwordPath, { ...update, csrf: false, status: 403 })
await request(passwordPath, { ...update, bearer: key.secret, status: 403 })
await request(passwordPath, { ...update, body: { ...change, currentPassword: 'wrong' }, status: 403 })
for (const newPassword of ['short', 'x'.repeat(129), change.currentPassword]) {
  await request(passwordPath, { ...update, body: { ...change, newPassword }, status: 400 })
}
assert.deepEqual(await request('/api/v1/users/me', { session: otherSession }), member)
const changed = await request(passwordPath, { ...update, status: 204, withHeaders: true })
const rotated = sessionCookie(changed.headers)
for (const session of [newSession, otherSession]) await request('/api/v1/users/me', { session, status: 401 })
assert.deepEqual(await request('/api/v1/users/me', { session: rotated }), member)
assert.deepEqual(await request('/api/v1/users/me', { session: null, bearer: key.secret }), member)
assert.deepEqual(await request('/api/v1/users/me'), adminAuthentication.data)
await request('/api/v1/sessions', { method: 'POST', body: secondCredentials, session: null, status: 401 })
const fresh = await request('/api/v1/sessions', {
  method: 'POST', body: { email: member.email, password: change.newPassword }, session: null, withHeaders: true, status: 201,
})
assert.deepEqual(fresh.data, member)
await request(tokenPath + '/' + key.token.id, { method: 'DELETE', session: rotated, status: 204 })
for (const session of [rotated, sessionCookie(fresh.headers), adminSession]) {
  await request('/api/v1/sessions/current', { method: 'DELETE', status: 204, session })
}
console.log('Password validation, session rotation and independent API access passed')
