import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

export async function checkMarketEvents(request, assertDecimals, memberSession) {
  const id = 'fx-' + randomUUID()
  const portfolio = '/api/v1/portfolios/' + id
  const transactions = portfolio + '/transactions'
  const catalog = '/api/v1/catalog/corporate-actions'
  const rates = '/api/v1/catalog/fx-rates'
  const splits = portfolio + '/corporate-actions'
  const post = (path, body, status = 200, session) => request(path, { method: 'POST', body, status, session })
  const summary = date => request(portfolio + '/summary?asOf=' + date)
  await post('/api/v1/portfolios', { id, name: 'Split and FX test', baseCurrency: 'EUR' }, 201)
  await post('/api/v1/catalog/instruments', {
    instrument: { id, name: 'Foreign share ' + id, symbol: 'FX', kind: 'STOCK', currency: 'USD' },
  }, 201)
  const buy = {
    type: 'BUY', date: '2021-01-04', instrumentId: id, quantity: '4', unitPrice: '25',
    amount: '100', fee: '1.05', currency: 'USD', externalReference: 'buy-' + id,
  }
  const foreign = portfolio + '/foreign-transactions'
  const payload = { booking: buy, exchangeRate: '0.9' }
  await post(foreign, { ...payload, exchangeRate: '0' }, 400)
  await post(foreign, { ...payload, booking: { ...buy, currency: 'EUR' } }, 400)
  await post(foreign, { ...payload, booking: { ...buy, currency: 'ZZZ' } }, 400)
  const saved = await post(foreign, payload, 201)
  assert.equal(saved.currency, 'EUR')
  assertDecimals(saved, { amount: '90', fee: '0.95', unitPrice: '22.5' })
  assert.equal(saved.settlement.currency, 'USD')
  assertDecimals(saved.settlement, { amount: '100', fee: '1.05', exchangeRate: '0.9', unitPrice: '25' })
  assert.equal((await post(foreign, payload, 201)).id, saved.id)
  await post(foreign, { ...payload, booking: { ...buy, currency: 'CHF' } }, 409)

  const fx = (date, rate) => ({ baseCurrency: 'USD', quoteCurrency: 'EUR', source: 'MANUAL', rates: [{ date, rate }] })
  const rate = fx('2021-01-01', '0.8')
  await post(rates, rate, 403, memberSession)
  await post(rates, { ...rate, baseCurrency: 'EUR' }, 400)
  await post(rates, { ...rate, rates: [...rate.rates, ...rate.rates] }, 400)
  await post(rates, fx('2021-01-01', '0.1234567890123456789'), 400)
  await post(rates, fx('2020-12-30', '0.7'))
  await post(rates, fx('2021-01-06', '0.6'))
  await post(rates, { ...fx('2021-01-06', '1.7'), baseCurrency: 'EUR', quoteCurrency: 'USD' }, 409)
  const prices = '/api/v1/instruments/' + id + '/prices'
  await post(prices, { source: 'MANUAL', currency: 'USD', prices: [{ date: '2021-01-05', close: '30' }] })
  const dollarId = 'usd-' + id
  const dollar = '/api/v1/portfolios/' + dollarId
  await post('/api/v1/portfolios', { id: dollarId, name: 'USD test', baseCurrency: 'USD' }, 201)
  await post(dollar + '/transactions', { ...buy, currency: 'EUR' }, 400)
  const direct = await post(dollar + '/transactions',
    { type: 'DEPOSIT', date: '2021-01-03', currency: 'USD', amount: '250', fee: '0' }, 201)
  assert.equal(direct.currency, 'USD')
  assertDecimals(direct, { amount: '250' })
  const booked = await post(dollar + '/foreign-transactions',
    { booking: { ...buy, currency: 'EUR' }, exchangeRate: '1.2' }, 201)
  assert.equal(booked.currency, 'USD')
  assertDecimals(booked, { amount: '120', fee: '1.26' })
  const yen = '/api/v1/portfolios/yen-' + id
  await post('/api/v1/portfolios', { id: 'yen-' + id, name: 'JPY test', baseCurrency: 'JPY' }, 201)
  const yenTrade = await post(yen + '/foreign-transactions',
    { booking: { ...buy, amount: '25.005', quantity: '1', unitPrice: '25.005' }, exchangeRate: '100' }, 201)
  assertDecimals(yenTrade, { amount: '2501', fee: '105', unitPrice: '2500.5' })
  const dollarSummary = await request(dollar + '/summary?asOf=2021-01-05')
  assert.equal(dollarSummary.currency, 'USD')
  assertDecimals(dollarSummary.positions[0], { marketValue: '120' })
  assert.equal(dollarSummary.positions[0].valuation.fx, null)
  const preferences = '/api/v1/users/me/portfolio'
  const previous = await request(preferences)
  const select = { method: 'PUT', body: { portfolioId: dollarId, displayCurrency: 'EUR' } }
  await request(preferences, { ...select, session: memberSession, status: 400 })
  try {
    await request(preferences, { ...select, status: 204 })
    const active = await request(preferences)
    assert.equal(active.portfolioId, dollarId)
    assert.equal(active.baseCurrency, 'USD')
    assert.equal(active.displayCurrency, 'EUR')
  } finally {
    await request(preferences, {
      method: 'PUT', status: 204,
      body: { portfolioId: previous.portfolioId, displayCurrency: previous.displayCurrency },
    })
  }

  const history = portfolio + '/history?from=2021-01-05&to=2021-01-05'
  if (!(await request(rates + '?baseCurrency=USD&quoteCurrency=EUR&to=2021-01-05')).some(r => r.date >= '2021-01-01')) {
    const carried = await summary('2021-01-05')
    assert.equal(carried.valuationComplete, true)
    assert.equal(carried.positions[0].valuation.fx.rateDate, '2020-12-30')
    assertDecimals(carried.positions[0], { marketValue: '84' })
    assert.ok(carried.warnings.some(w => w.code === 'STALE_FX_RATE' && w.instrumentId === id))
    const daily = await request(history)
    assert.equal(daily.points[0].complete, true)
    assertDecimals(daily.points[0], { marketValue: '84' })
    assert.ok(daily.warnings.some(w => w.code === 'STALE_FX_RATE' && w.instrumentId === id))
  }
  await post(rates, rate)
  assert.equal((await post(rates, rate)).changed, 0)
  const fresh = await summary('2021-01-05')
  assert.ok(!fresh.warnings.some(w => w.code === 'STALE_FX_RATE'))
  const mark = fresh.positions[0].valuation
  assertDecimals(mark, { price: '24' })
  assertDecimals(mark.fx, { originalPrice: '30', exchangeRate: '0.8' })
  assert.equal(mark.fx.rateDate, '2021-01-01')
  assertDecimals((await request(history)).points[0], { marketValue: '96' })
  await post(rates, fx('2021-01-01', '0.85'))
  assertDecimals((await summary('2021-01-05')).positions[0], { costBasis: '90.95', marketValue: '102' })
  assert.deepEqual(await request(transactions + '/' + saved.id), saved)
  await post(prices, { source: 'EODHD.FX.EU', currency: 'EUR', prices: [{ date: '2021-01-05', close: '23' }] })
  assertDecimals((await summary('2021-01-05')).positions[0].valuation, { price: '23' })

  const profile = '/api/v1/catalog/instruments/' + id
  const manual = (await request(profile + '/price-feeds')).find(f => f.provider === 'MANUAL')
  await request(profile + '/preferred-price-feed', { method: 'PUT', body: { feedId: manual.id }, status: 204 })
  assertDecimals((await summary('2021-01-05')).positions[0].valuation, { price: '25.5' })
  assertDecimals((await request(history)).points[0], { marketValue: '102' })
  await request(profile + '/preferred-price-feed', { method: 'DELETE', status: 204 })
  assertDecimals((await summary('2021-01-05')).positions[0].valuation, { price: '23' })

  // Broker first. A private delta cannot change another portfolio or the shared catalog.
  const imported = { type: 'SPLIT', instrumentId: id, date: '2021-01-07', timestamp: '2021-01-07T12:00:00Z',
    amount: '0', quantity: '4', currency: 'USD', externalReference: 'tr:early-' + id }
  const brokerFile = { source: 'TRADE_REPUBLIC', filename: 'first.csv', transactions: [imported] }
  assert.equal((await post(dollar + '/imports', brokerFile)).added, 1)
  const privateSummary = await request(dollar + '/summary?asOf=2021-01-07')
  assertDecimals(privateSummary.positions[0], { quantity: '8', marketValue: '120' })
  assert.equal(privateSummary.assetResults[0].splits[0].inCatalog, false)
  assertDecimals((await summary('2021-01-07')).positions[0], { quantity: '4' })
  assertDecimals((await request(prices + '?preferred=true&currency=USD')).items[0], { splitAdjustedClose: '30' })

  const action = { instrumentId: id, exDate: '2021-01-07', newUnits: 2, oldUnits: 1, source: 'MANUAL' }
  await post(catalog, action, 403, memberSession)
  await request(splits, { status: 404, session: memberSession })
  await post(catalog, { ...action, newUnits: 1 }, 400)
  await post(catalog, { ...action, newUnits: 2.5 }, 400)
  assert.equal((await post(catalog, action)).changed, 1)
  assert.equal((await post(catalog, { ...action, newUnits: 4, oldUnits: 2 })).changed, 0)
  await post(catalog, { ...action, newUnits: 3 }, 409)
  const afterSync = await request(dollar + '/summary?asOf=2021-01-07')
  assertDecimals(afterSync.positions[0], { quantity: '8', marketValue: '120' })
  assert.equal(afterSync.assetResults[0].splits.length, 1)
  assert.equal(afterSync.assetResults[0].splits[0].inCatalog, true)
  assert.equal((await post(dollar + '/imports', brokerFile)).duplicates, 1)
  const automatic = await summary(action.exDate)
  assertDecimals(automatic.positions[0], { quantity: '8', costBasis: '90.95', marketValue: '92' })
  assertDecimals(automatic.positions[0].valuation, { price: '11.5' })
  assert.equal(automatic.assetResults[0].splits[0].transactionId, null)
  assert.equal(automatic.assetResults[0].splits[0].inCatalog, true)
  assertDecimals((await summary('2021-01-06')).positions[0], { quantity: '4', marketValue: '92' })
  assertDecimals(await request('/api/v1/instruments/' + id), { close: '15' })
  const chart = async () => (await request(prices + '?preferred=true&currency=USD')).items
  assertDecimals((await chart())[0], { close: '30', splitAdjustedClose: '15' })
  await post(catalog, { ...action, exDate: '2021-01-08', newUnits: 1, oldUnits: 2 })
  const future = { ...action, exDate: '2100-01-01' }
  await post(catalog, future)
  const instrumentActions = await request(catalog + '?instrumentId=' + id)
  assert.deepEqual(instrumentActions.map(item => item.exDate), [future.exDate, '2021-01-08', action.exDate])
  assert.deepEqual(await request(catalog + '?instrumentId=missing-' + id), [])
  await request(catalog + '?instrumentId=invalid!', { status: 400 })
  // Opposite splits cancel. A future split cannot affect today's chart.
  assertDecimals((await chart())[0], { close: '30', splitAdjustedClose: '30' })
  const futureId = (await request(catalog)).find(item => item.instrumentId === id && item.exDate === future.exDate).id
  const book = (id, expectedUnits, status = 200) =>
    request(splits + '/' + id + '/booking', { method: 'PUT', body: { expectedUnits }, status })
  const [offer, waiting, upcoming] = await request(splits)
  assert.equal(upcoming.state, 'UPCOMING')
  await book(futureId, '4', 409)
  await request(catalog + '/' + futureId, { method: 'DELETE', session: memberSession, status: 403 })
  await request(catalog + '/' + futureId, { method: 'DELETE', status: 204 })
  assert.equal(waiting.state, 'WAITING')
  assertDecimals(waiting, { beforeUnits: '8', afterUnits: '4' })
  assertDecimals((await summary(waiting.exDate)).positions[0], { quantity: '4', marketValue: '92' })
  await book(waiting.actionId, '4', 409)
  assert.equal(offer.state, 'AVAILABLE')
  assertDecimals(offer, { beforeUnits: '4', afterUnits: '8' })
  await book(offer.actionId, '3', 409)
  const sale = { type: 'SELL', instrumentId: id, date: action.exDate, timestamp: '2021-01-07T10:00:00Z',
    quantity: '2', unitPrice: '20', amount: '40', currency: 'EUR' }
  await post(transactions, sale, 201)
  assertDecimals((await summary(waiting.exDate)).positions[0], { quantity: '3', costBasis: '68.2125' })
  const [first, retry] = await Promise.all([1, 2].map(() => book(offer.actionId, '4')))
  assert.equal(first.id, retry.id)
  assert.equal(first.corporateActionId, offer.actionId)
  assertDecimals(first, { quantity: '4', amount: '0' })
  assert.equal((await request(splits))[0].state, 'APPLIED')
  assertDecimals((await summary(action.exDate)).positions[0], { quantity: '6', costBasis: '68.2125' })
  await request(catalog + '/' + offer.actionId, { method: 'DELETE', status: 409 })
  await post(transactions + '/' + saved.id + '/cancellations', {}, 409)
  await post(transactions, { ...sale, date: '2021-01-06', timestamp: null }, 409)
  await post(transactions, { ...sale, type: 'SPLIT', unitPrice: null, amount: '0' }, 409)
  const brokerSplit = { type: 'SPLIT', instrumentId: id, date: action.exDate, timestamp: '2021-01-07T12:00:00Z',
    amount: '0', quantity: '4', currency: 'EUR', externalReference: 'tr:split-' + id }
  const csv = row => post(portfolio + '/imports', { source: 'TRADE_REPUBLIC', filename: 'split.csv', transactions: [row] })
  assert.equal((await csv(brokerSplit)).duplicates, 1)
  assert.equal((await csv({ ...brokerSplit, quantity: '5' })).conflicts, 1)
  const reverse = (await request(splits))[1]
  const reversed = await book(reverse.actionId, reverse.beforeUnits)
  assertDecimals(reversed, { quantity: '-3' })
  assertDecimals((await summary(reverse.exDate)).positions[0], { quantity: '3', costBasis: '68.2125' })
  await post(transactions + '/' + reversed.id + '/cancellations', {}, 204)
  assert.equal((await csv({ ...brokerSplit, date: reverse.exDate, externalReference: 'tr:reverse-' + id, quantity: '-3' })).added, 1)
  assert.equal((await request(splits))[1].state, 'BOOKED')
  assertDecimals((await summary(reverse.exDate)).positions[0], { quantity: '3', costBasis: '68.2125' })
  await book(reverse.actionId, '6', 409)
  await post(catalog, { ...action, exDate: '2021-01-09', newUnits: 1, oldUnits: 7 })
  assert.equal((await request(splits))[2].state, 'REVIEW')
  const instrument = '/api/v1/instruments/' + id
  await post(prices, { source: 'MANUAL', currency: 'USD', prices: [{ date: '2021-01-08', close: '33' }] })
  // Only the 1-for-7 event after the Jan 8 close applies to that bar.
  assertDecimals((await chart()).at(-1), { close: '33', splitAdjustedClose: '231' })
  assertDecimals(await request(instrument), { dailyChangePct: '10', close: '231' })
  await post(prices, { source: 'MANUAL', currency: 'EUR', prices: [{ date: '2021-01-09', close: '11' }] })
  await post(prices, { source: 'MANUAL', currency: 'USD', prices: [
    { date: '2021-01-11', close: '20' }, { date: '2021-01-12', close: '19' },
  ] })
  assertDecimals(await request(instrument), { dailyChangePct: '-5' })
  console.log('Foreign settlements, historical FX, split entitlement, FIFO, duplicate imports and role checks passed')
}
