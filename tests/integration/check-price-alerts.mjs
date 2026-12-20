import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { setTimeout as delay } from 'node:timers/promises'

export async function checkPriceAlerts(request, problem, { memberSession, memberKey, adminKey }) {
  const alerts = '/api/v1/users/me/price-alerts'
  const inbox = '/api/v1/users/me/notifications'
  const session = { session: memberSession }
  const id = 'alert-' + randomUUID()
  const instrument = { id, name: 'Alarm Test', symbol: 'ALERT', kind: 'STOCK', currency: 'EUR' }
  const prices = (currency, items) => request('/api/v1/instruments/' + id + '/prices', {
    method: 'POST', body: { currency, source: 'MANUAL', prices: items.map(([date, close]) => ({ date, close })) },
  })
  const values = { instrumentId: id, currency: 'EUR', rule: 'AT_OR_ABOVE', threshold: '110' }
  const create = (body) => request(alerts, { ...session, method: 'POST', body, status: 201 })
  const quotes = alerts + '/quotes?instrumentId=' + id

  await problem(alerts, 401, { session: null })
  await problem(quotes, 404, session)
  await request('/api/v1/catalog/instruments', { method: 'POST', body: { instrument }, status: 201 })
  await problem(alerts, 403, { ...session, method: 'POST', body: values, csrf: false })
  for (const invalid of [{ threshold: '0' }, { rule: 'DRAWDOWN', threshold: '100' }, { currency: 'JPY' }]) {
    await problem(alerts, 400, { ...session, method: 'POST', body: { ...values, ...invalid } })
  }
  const waiting = await create(values)
  assert.deepEqual(waiting.quote, { currency: 'EUR', date: null, close: null, peak: null })
  await problem(alerts + '/' + waiting.id, 404, { ...adminKey.auth, method: 'DELETE' })
  await problem(alerts + '/' + waiting.id, 404, { ...adminKey.auth, method: 'PUT', body: values })
  assert.ok(!(await request(alerts, adminKey.auth)).some(alert => alert.id === waiting.id))
  await request(alerts + '/' + waiting.id, { ...memberKey.auth, method: 'DELETE', status: 204 })

  // An old maximum, a pre-split observation and another currency must not inflate the peak.
  await request('/api/v1/catalog/corporate-actions', {
    method: 'POST', body: { instrumentId: id, exDate: '2024-01-03', newUnits: 2, oldUnits: 1, source: 'MANUAL' },
  })
  await prices('EUR', [['2022-01-01', '500'], ['2024-01-02', '200'], ['2024-01-03', '95']])
  await prices('USD', [['2024-01-03', '220']])
  const eur = (await request(quotes, session)).find(q => q.currency === 'EUR')
  assert.deepEqual(eur, { currency: 'EUR', date: '2024-01-03', close: '95', peak: '100' })
  const immediate = await create({ ...values, rule: 'AT_OR_BELOW', threshold: '95' })
  assert.ok(immediate.triggeredAt)
  await problem(alerts + '/' + immediate.id, 409, { ...session, method: 'PUT', body: values })
  const above = await create(values)
  const drawdown = await create({ ...values, rule: 'DRAWDOWN', threshold: '15' })
  const changed = await request(alerts + '/' + above.id, {
    ...memberKey.auth, method: 'PUT', body: { ...values, threshold: '120' },
  })
  assert.equal(changed.threshold, '120')
  assert.equal(changed.triggeredAt, null)
  assert.equal(drawdown.triggeredAt, null)
  assert.equal((await request(inbox, session)).length, 1)

  // Both alarms fire during one import even though the last point meets neither condition.
  await prices('EUR', [['2024-01-04', '120'], ['2024-01-05', '102'], ['2024-01-08', '114']])
  const deadline = Date.now() + 45000
  let list
  do {
    list = await request(alerts, session)
    if (list.length === 3 && list.every(alert => alert.triggeredAt)) break
    await delay(500)
  } while (Date.now() < deadline)
  assert.equal(list.find(a => a.id === above.id).quote.date, '2024-01-04')
  assert.equal(list.find(a => a.id === drawdown.id).quote.date, '2024-01-05')
  assert.equal(list.find(a => a.id === drawdown.id).quote.peak, '120')
  const messages = await request(inbox, memberKey.auth)
  assert.equal(messages.length, 3)
  assert.ok(messages.every(m => m.type === 'PRICE_ALERT' && !m.readAt && m.title.includes('ALERT')))
  assert.ok(messages.some(m => m.body.includes('15 %') && m.body.includes('102 EUR')))
  for (const alert of list) await request(alerts + '/' + alert.id, { ...session, method: 'DELETE', status: 204 })
  assert.deepEqual(await request(inbox, session), messages)
  for (const message of messages) await request(inbox + '/' + message.id, { ...session, method: 'DELETE', status: 204 })
}
