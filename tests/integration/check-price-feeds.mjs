import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

export async function checkPriceFeeds(request, memberSession, otherId) {
  const id = 'feeds-' + randomUUID()
  const symbol = 'FEED' + id.slice(-8).toUpperCase()
  const instrument = { id, name: 'Feed test ' + id, symbol, kind: 'STOCK', currency: 'USD' }
  const catalog = '/api/v1/catalog/instruments/' + id
  const prices = '/api/v1/instruments/' + id + '/prices'
  const choices = catalog + '/price-feeds'
  const preference = catalog + '/preferred-price-feed'
  const edit = (body) => request(catalog, { method: 'PUT', status: 204, body })
  const select = feedId => ({ method: 'PUT', body: { feedId }, status: 204 })
  const csv = rows => request('/api/v1/catalog/exchange/import/csv', {
    method: 'POST', body: Buffer.from('symbol,venue,listing_symbol,currency,source,quote_date,close_price\n' + rows),
  })

  await request(choices, { status: 404 })
  await request('/api/v1/catalog/instruments', { method: 'POST', status: 201, body: { instrument } })
  assert.deepEqual(await request(choices), [])
  const first = `${symbol},XNAS,${symbol},USD,EODHD.${symbol}.US,2024-01-03,55\n`
  await csv(first)
  const [us] = await request(choices, { session: memberSession })
  assert.deepEqual([us.venue, us.symbol, us.currency, us.provider, us.providerSymbol, us.latestQuoteDate, us.preferred],
    ['XNAS', symbol, 'USD', 'EODHD', symbol + '.US', '2024-01-03', false])
  assert.equal((await request(catalog)).providerSymbol, null)
  await edit({ instrument, providerSymbol: us.providerSymbol, quoteCurrency: 'USD' })
  assert.deepEqual(await request(choices), [us])

  await csv(`${symbol},XNAS,${symbol},USD,OTHER.${symbol},2024-01-03,56\n`)
  const alternative = (await request(choices)).find(f => f.provider === 'OTHER')
  const pick = select(alternative.id)
  await request(preference, { ...pick, session: memberSession, status: 403 })
  await request(preference, { ...select('9223372036854775808'), status: 400 })
  await request('/api/v1/catalog/instruments/' + otherId + '/preferred-price-feed', { ...pick, status: 404 })
  await request(preference, pick)
  await request(preference, pick)
  assert.deepEqual((await request(choices)).filter(f => f.preferred).map(f => f.id), [alternative.id])
  assert.equal((await request(catalog)).providerSymbol, us.providerSymbol)
  assert.equal((await request(catalog)).syncEnabled, false)
  const latest = async () => (await request(prices + '?preferred=true&currency=USD')).items.at(-1).source
  assert.equal(await latest(), 'OTHER.' + symbol)

  // A new provider setting starts without a venue. The first unambiguous import fills it in place.
  await edit({ instrument, providerSymbol: symbol + '.F', quoteCurrency: 'EUR' })
  const empty = (await request(choices)).find(f => f.currency === 'EUR')
  assert.equal(empty.latestQuoteDate, null)
  assert.equal(empty.venue, null)
  await csv(`${symbol},XFRA,${symbol},EUR,EODHD.${symbol}.F,2024-01-02,49\n`)
  assert.equal((await request(choices)).length, 3)
  assert.equal((await request(choices)).find(f => f.id === empty.id).venue, 'XFRA')
  await edit({ instrument })
  assert.equal(await latest(), 'OTHER.' + symbol)

  await request(preference, { method: 'DELETE', session: memberSession, status: 403 })
  await request(preference, { method: 'DELETE', status: 204 })
  await request(preference, { method: 'DELETE', status: 204 })
  assert.equal(await latest(), 'EODHD.' + us.providerSymbol)
  assert.equal((await request(choices)).some(f => f.preferred), false)
  // A valuation preference must not silently choose the destination of ambiguous provider writes.
  await csv(first.replace('XNAS', 'XNYS'))
  await request(preference, select(us.id))
  await request(catalog, { method: 'PUT', status: 409, body: { instrument, providerSymbol: us.providerSymbol, quoteCurrency: 'USD' } })
  assert.equal((await request(catalog)).providerSymbol, null)
  assert.equal((await request(choices)).length, 4)
  console.log('Listing identity, sync independence, price preferences and admin permissions passed')
}
