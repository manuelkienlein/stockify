import assert from 'node:assert/strict'
import { randomBytes } from 'node:crypto'

export async function checkImportMappings(request) {
  const suffix = randomBytes(5).toString('hex')
  const isin = 'DE' + suffix.slice(0, 9).toUpperCase() + '0'
  const symbol = 'C' + suffix.toUpperCase()
  const stock = { id: 'tr-' + isin.toLowerCase(), isin, kind: 'STOCK', symbol: isin, name: 'Broker stock', currency: 'EUR' }
  const coin = { id: 'tr-' + symbol.toLowerCase(), kind: 'CRYPTO', symbol, name: 'Broker coin', currency: 'EUR' }
  const instruments = [stock, coin]
  const portfolio = await request('/api/v1/portfolios', {
    method: 'POST', status: 201, body: { id: 'matching-' + suffix, name: 'Matching ' + suffix, baseCurrency: 'EUR' },
  })
  const path = '/api/v1/portfolios/' + portfolio.id
  const filename = 'trade-republic.csv'
  const staged = await request(path + '/imports', {
    method: 'POST', body: {
      filename, source: 'TRADE_REPUBLIC', instruments,
      transactions: [
        { type: 'BUY', date: '2024-01-05', instrumentId: stock.id, quantity: '5', unitPrice: '10', amount: '50' },
        { type: 'DIVIDEND', date: '2024-03-05', instrumentId: stock.id, amount: '4' },
        { type: 'TAX', date: '2024-03-05', instrumentId: stock.id, amount: '1' },
        { type: 'SELL', date: '2024-04-05', instrumentId: stock.id, quantity: '2', unitPrice: '10', amount: '20' },
        { type: 'BUY', date: '2024-01-05', instrumentId: coin.id, quantity: '1', unitPrice: '10', amount: '10' },
      ].map((row, i) => ({
        ...row, currency: 'EUR', externalReference: `tr:${suffix}:${i === 2 ? '1:tax' : i}`,
      })),
    },
  })
  assert.equal(staged.pending, 5)
  const resume = path + '/imports/' + staged.pendingId + '/attempts'
  const catalog = '/api/v1/catalog/instruments'
  const create = instrument => request(catalog, { method: 'POST', status: 201, body: { instrument } })

  async function checkPending(...missing) {
    assert.deepEqual(await request(path + '/pending-imports'), [{
      id: staged.pendingId, filename, bookings: 5, matched: 2 - missing.length, unresolved: missing.length,
    }])
    const identifiers = await request('/api/v1/catalog/pending-identifiers')
    const ours = identifiers.filter(item => instruments.some(i => i.id === item.brokerId))
    assert.deepEqual(ours.map(item => item.brokerId).sort(), missing.map(i => i.id).sort())
    assert.equal((await request(path + '/transactions')).total, 0)
    return ours
  }

  const matchPath = '/api/v1/catalog/import-matches'
  async function matches() {
    const all = await request(matchPath)
    return all.filter(m => instruments.some(i => i.id === m.identifier.brokerId))
  }
  const assign = body => request(matchPath, { method: 'POST', body })

  await checkPending(stock, coin)
  const open = await matches()
  assert.equal(open.length, 2)
  assert.ok(open.every(m => !m.instrumentId && !m.confirmed))
  await request(matchPath, { method: 'POST', body: open, status: 400 })
  const partial = resume + '?allowPartial=true'
  const stockPending = path + '/pending-imports?isin=' + isin
  await request(partial, { method: 'POST', status: 409 })
  await request(path + '/pending-imports?isin=invalid', { status: 400 })
  const catalogStock = { ...stock, id: 'stock-' + suffix, symbol: 'EXAMPLE', name: 'Catalog ' + suffix, currency: 'USD' }
  await create(catalogStock)
  await checkPending(coin)
  assert.deepEqual(await request(stockPending), await request(path + '/pending-imports'))
  await request(resume, { method: 'POST', status: 409 })

  const catalogCoin = { ...coin, id: 'coin-' + suffix, name: 'First ' + suffix, currency: 'USD' }
  await create(catalogCoin)
  await checkPending()
  const recognized = await matches()
  assert.equal(recognized.find(m => m.identifier.isin === isin).instrumentId, catalogStock.id)
  assert.equal(recognized.find(m => !m.identifier.isin).instrumentId, catalogCoin.id)
  assert.ok(recognized.every(m => !m.confirmed))
  assert.equal(await assign(recognized.map(m => ({ ...m, instrumentId: 'wrong-target' }))), 0)
  // A later catalog update can make the ticker ambiguous again.
  await create({ ...catalogCoin, id: 'other-' + suffix, name: 'Other ' + suffix })
  const [unresolved] = await checkPending(coin)
  // The stale bulk action must skip the now ambiguous coin, even when submitted twice.
  assert.equal(await assign(recognized), 1)
  assert.equal(await assign(recognized), 0)
  const after = await matches()
  assert.equal(after.find(m => m.identifier.isin === isin).confirmed, true)
  assert.ok(!after.find(m => !m.identifier.isin).instrumentId)
  await checkPending(coin)
  // Research must see the stock as soon as the owner books the matched groups.
  const booked = await request(partial, { method: 'POST' })
  assert.equal(booked.added, 4)
  assert.equal(booked.pending, 1)
  assert.equal(booked.pendingId, staged.pendingId)
  assert.deepEqual(await request(stockPending), [])
  assert.deepEqual(await request(path + '/pending-imports'), [{
    id: staged.pendingId, filename, bookings: 1, matched: 0, unresolved: 1,
  }])
  await request(partial, { method: 'POST', status: 409 })
  const history = await request(path + '/transactions?instrumentId=' + catalogStock.id)
  assert.deepEqual(history.items.map(row => row.type).sort(), ['BUY', 'DIVIDEND', 'SELL', 'TAX'])
  const summary = await request(path + '/summary?asOf=2024-06-01')
  assert.equal(Number(summary.positions.find(p => p.instrumentId === catalogStock.id).quantity), 3)
  assert.equal(Number(summary.assetResults.find(p => p.instrumentId === catalogStock.id).dividends), 4)

  await request(catalog + '/' + catalogCoin.id + '/identifier-mappings', { method: 'POST', status: 204, body: unresolved })
  assert.equal((await request(path + '/pending-imports'))[0].matched, 1)
  assert.equal((await matches())[0].confirmed, true)
  assert.equal((await request(resume, { method: 'POST' })).added, 1)
  assert.equal((await request(path + '/imports/' + staged.pendingId)).added, 5)
  const ledger = await request(path + '/transactions')
  assert.equal(ledger.total, 5)
  assert.equal(ledger.items.filter(item => item.instrumentId === catalogCoin.id).length, 1)
  assert.deepEqual(await request(path + '/pending-imports'), [])
  assert.deepEqual(await matches(), [])
  console.log('Partial import exposes stock holdings and dividends, preserves unresolved coins and avoids duplicate bookings')
}
