import { checkPriceAlerts } from './check-price-alerts.mjs'
import { checkNotifications } from './check-notifications.mjs'
import { checkAdministration } from './check-administration.mjs'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { readFile } from 'node:fs/promises'

// Runs inside the existing disposable-database smoke test, with two distinct account owners.
export async function checkApi(request, { adminSession, memberSession, member, portfolioPath, instrumentId }) {
  const spec = JSON.parse(await readFile(new URL('../../core/src/main/resources/META-INF/openapi.json', import.meta.url)))
  const published = await request('/q/openapi?format=json')
  assert.deepEqual(published.paths, spec.paths)
  assert.deepEqual(published.components, spec.components)

  const tokens = '/api/v1/users/me/access-tokens'
  const issue = async (session, role, lifetime) => {
    const { data, headers } = await request(tokens, {
      method: 'POST',
      session,
      body: { name: 'CI', role, lifetime },
      status: 201,
      withHeaders: true,
    })
    const path = tokens + '/' + data.token.id
    assert.equal(new URL(headers.get('location')).pathname, path)
    assert.equal(headers.get('cache-control'), 'no-store')
    assert.ok(data.secret.startsWith('stockify_'))
    assert.equal(data.token.role, role ?? 'USER')
    assert.deepEqual(Object.keys(data.token).sort(), ['createdAt', 'expiresAt', 'id', 'name', 'role'])
    if (lifetime === 'UNLIMITED') {
      assert.equal(data.token.expiresAt, null)
    } else {
      const days = (Date.parse(data.token.expiresAt) - Date.parse(data.token.createdAt)) / 86400000
      const expected = { P7D: 7, P30D: 30, P90D: 90, P1Y: 365, P3Y: 1095, P5Y: 1825 }[lifetime ?? 'P30D']
      // Calendar years may include leap days. Allow for a change in daylight saving time.
      assert.ok(days >= expected - 0.1 && days <= expected + (lifetime?.endsWith('Y') ? 2.1 : 0.1))
    }
    assert.deepEqual(await request(path, { session }), data.token)
    const listed = await request(tokens, { session })
    assert.deepEqual(
      listed.find((t) => t.id === data.token.id),
      data.token,
    )
    assert.ok(listed.every((t) => !('secret' in t) && !('tokenHash' in t)))
    return { path, session, auth: { session: null, csrf: false, bearer: data.secret } }
  }

  const problem = async (path, status, options) => {
    const { data, headers } = await request(path, {
      ...options,
      status,
      contentType: 'application/problem+json',
      withHeaders: true,
    })
    assert.equal(data.status, status)
    assert.equal(data.instance, path.split('?')[0])
    assert.ok(data.detail && data.title)
    if (status === 401) assert.equal(headers.get('www-authenticate'), 'Bearer')
  }

  await problem('/api/v1/catalog/import-matches', 403, { session: memberSession })
  await problem('/api/v1/catalog/import-matches', 403, { session: memberSession, method: 'POST', body: [] })

  const invalid = { method: 'POST', session: memberSession, body: { name: 'CI' } }
  await problem(tokens, 403, { ...invalid, csrf: false })
  await problem(tokens, 400, { ...invalid, body: { name: 'CI', expiresInDays: 45 } })
  await problem(tokens, 400, { ...invalid, body: { name: 'CI', lifetime: 'P10Y' } })
  await problem(tokens, 400, { ...invalid, body: { name: 'CI', lifetime: 'UNLIMITED', expiresInDays: 7 } })
  await problem(tokens, 400, { ...invalid, body: { name: 'CI', role: 'INVALID' } })
  await problem(tokens, 400, { ...invalid, body: { name: 'CI', scope: 'ADMIN' } })
  await problem(tokens, 403, { ...invalid, body: { name: 'CI', role: 'ADMIN' } })
  await problem('/api/v1/instruments?limit=invalid', 400, { session: memberSession })
  await problem('/api/v1/instruments/' + instrumentId + '/fundamentals/history?year=2024&period=bad&source=MANUAL&currency=EUR', 400, {
    session: adminSession,
  })
  for (const flags of ['preview=invalid', 'preview=', 'preview', 'preview=false&preview=true']) {
    await problem('/api/v1/catalog/exchange/import/csv?' + flags, 400, {
      method: 'POST',
      session: memberSession,
      body: Buffer.from('invalid'),
    })
  }

  for (const lifetime of spec.components.schemas.TokenLifetime.enum) {
    const key = await issue(memberSession, 'USER', lifetime)
    assert.deepEqual(await request('/api/v1/users/me', key.auth), member)
    await request(key.path, { session: memberSession, method: 'DELETE', status: 204 })
    await problem('/api/v1/users/me', 401, key.auth)
  }

  const memberKey = await issue(memberSession)
  const standard = await issue(adminSession)
  const adminKey = await issue(adminSession, 'ADMIN')
  const home = '/api/v1/portfolios/' + member.portfolioId
  assert.deepEqual(await request('/api/v1/users/me', memberKey.auth), member)
  assert.equal((await request(home, memberKey.auth)).id, member.portfolioId)
  assert.equal(
    (
      await request('/api/v1/instruments/lookup', {
        ...memberKey.auth,
        method: 'POST',
        body: [instrumentId],
      })
    )[0].id,
    instrumentId,
  )
  await problem(portfolioPath, 404, memberKey.auth)
  await problem(tokens, 403, memberKey.auth)
  await problem(tokens, 403, { ...invalid, bearer: memberKey.auth.bearer })
  await problem(memberKey.path, 404, { session: adminSession, method: 'DELETE' })
  const admin = await request('/api/v1/users/me', { session: adminSession })
  assert.deepEqual(await request('/api/v1/users/me', standard.auth), { ...admin, role: 'USER' })
  assert.deepEqual(await request('/api/v1/users/me', adminKey.auth), admin)
  await problem('/api/v1/admin/market-data', 403, { ...standard.auth, session: adminSession })
  await problem('/api/v1/admin/market-data/status', 403, standard.auth)
  await problem('/api/v1/admin/market-data/catalog', 403, standard.auth)
  await problem('/api/v1/admin/market-data/catalog/subscription', 403, { ...standard.auth, method: 'POST', body: {} })
  await problem('/api/v1/admin/market-data/eodhd-schedule', 403, { ...standard.auth, method: 'PUT', body: {} })
  await problem('/api/v1/admin/market-data/management/jobs', 403, standard.auth)
  await problem('/api/v1/admin/market-data/pull', 403, standard.auth)
  await problem('/api/v1/admin/market-data/pull', 403, { ...standard.auth, method: 'POST' })
  await problem('/api/v1/catalog/instruments', 403, { ...standard.auth, method: 'POST', body: {} })
  await problem('/api/v1/catalog/instruments', 403, { ...memberKey.auth, method: 'POST', body: {} })
  const sync = '/api/v1/catalog/instruments/' + instrumentId + '/sync-runs'
  await problem(sync, 403, standard.auth)
  await problem(sync, 403, { ...memberKey.auth, method: 'POST', body: {} })
  // Manual sync status remains available with a disabled schedule.
  const syncStatus = await request(sync, adminKey.auth)
  assert.equal(syncStatus.instrumentId, instrumentId)
  assert.equal(syncStatus.marketDataConfigured, false)
  await problem(sync, 409, { ...adminKey.auth, method: 'POST', body: { source: 'MARKET_DATA' } })
  await request('/api/v1/portfolios', adminKey.auth)
  await problem(home, 404, adminKey.auth)
  await request('/api/v1/admin/market-data', adminKey.auth)
  await problem('/api/v1/admin/market-data/management/jobs', 403, adminKey.auth)
  await request('/api/v1/admin/market-data/runs', adminKey.auth)
  await request('/api/v1/admin/metrics', { ...adminKey.auth, contentType: 'text/plain' })
  await problem('/api/v1/admin/metrics', 403, standard.auth)
  await problem('/api/v1/admin/market-data/runs', 403, standard.auth)
  await problem('/api/v1/admin/market-data/runs/' + randomUUID(), 404, adminKey.auth)

  const tx = home + '/transactions'
  const payment = { type: 'DEPOSIT', date: '2025-01-03', amount: '123.45', externalReference: randomUUID() }
  const created = await request(tx, { ...memberKey.auth, method: 'POST', body: payment, status: 201, withHeaders: true })
  const retried = await request(tx, { ...memberKey.auth, method: 'POST', body: payment, status: 201 })
  assert.equal(retried.id, created.data.id)
  const location = tx + '/' + created.data.id
  assert.equal(new URL(created.headers.get('location')).pathname, location)
  assert.deepEqual(await request(location, memberKey.auth), created.data)
  await request(location + '/cancellations', {
    ...memberKey.auth,
    method: 'POST',
    body: { reason: 'CI' },
    status: 204,
  })
  await problem(location, 404, memberKey.auth)
  await checkNotifications(request, problem, { memberSession, member, adminKey, standard, memberKey })
  await checkPriceAlerts(request, problem, { memberSession, memberKey, adminKey })
  await checkAdministration(request, problem, issue, {
    memberSession, member, adminKey, standard, memberKey, instrumentId,
  })
  for (const token of [memberKey, standard, adminKey]) {
    await request(token.path, { method: 'DELETE', session: token.session, status: 204 })
    await problem('/api/v1/users/me', 401, { ...token.auth, session: token.session })
  }
  console.log('Published API, token roles, ownership, write operations and revocation passed')
}
