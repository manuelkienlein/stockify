import { checkAdministration } from './check-administration.mjs'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { readFile } from 'node:fs/promises'

// Runs inside the existing disposable-database smoke test, with two distinct account owners.
export async function checkApi(request, { adminSession, memberSession, member, portfolioPath, instrumentId }) {
  const spec = JSON.parse(await readFile(new URL('../src/main/resources/META-INF/openapi.json', import.meta.url)))
  const published = await request('/q/openapi?format=json')
  assert.deepEqual(published.paths, spec.paths)
  assert.deepEqual(published.components, spec.components)

  const tokens = '/api/v1/users/me/access-tokens'
  const issue = async (session, scope) => {
    const { data, headers } = await request(tokens, {
      method: 'POST',
      session,
      body: { name: 'CI', scope },
      status: 201,
      withHeaders: true,
    })
    const path = tokens + '/' + data.token.id
    assert.equal(new URL(headers.get('location')).pathname, path)
    assert.equal(headers.get('cache-control'), 'no-store')
    assert.ok(data.secret.startsWith('stockify_'))
    assert.equal(data.token.scope, scope ?? 'READ_ONLY')
    assert.ok(Date.parse(data.token.expiresAt) > Date.parse(data.token.createdAt))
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

  const invalid = { method: 'POST', session: memberSession, body: { name: 'CI' } }
  await problem(tokens, 403, { ...invalid, csrf: false })
  await problem(tokens, 400, { ...invalid, body: { name: 'CI', expiresInDays: 366 } })
  await problem(tokens, 400, { ...invalid, body: { name: 'CI', scope: 'INVALID' } })
  await problem(tokens, 403, { ...invalid, body: { name: 'CI', scope: 'CATALOG_WRITE' } })
  await problem(tokens, 403, { ...invalid, body: { name: 'CI', scope: 'USER_ADMIN' } })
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

  const read = await issue(memberSession)
  const write = await issue(memberSession, 'PORTFOLIO_WRITE')
  const catalog = await issue(adminSession, 'CATALOG_WRITE')
  const home = '/api/v1/portfolios/' + member.portfolioId
  assert.deepEqual(await request('/api/v1/users/me', read.auth), member)
  assert.equal((await request(home, read.auth)).id, member.portfolioId)
  assert.equal(
    (
      await request('/api/v1/instruments/lookup', {
        ...read.auth,
        method: 'POST',
        body: [instrumentId],
      })
    )[0].id,
    instrumentId,
  )
  await problem(portfolioPath, 404, read.auth)
  await problem(tokens, 403, read.auth)
  await problem(tokens, 403, { ...invalid, bearer: write.auth.bearer })
  await problem(read.path, 404, { session: adminSession, method: 'DELETE' })
  await problem(home + '/transactions', 403, { ...read.auth, session: adminSession, method: 'POST', body: {} })
  await problem('/api/v1/instruments', 403, { ...write.auth, method: 'POST', body: {} })
  await problem('/api/v1/portfolios', 403, catalog.auth)
  await request('/api/v1/admin/market-data', catalog.auth)
  await problem('/api/v1/admin/market-data/runs/' + randomUUID(), 404, catalog.auth)

  const tx = home + '/transactions'
  const payment = { type: 'DEPOSIT', date: '2025-01-03', amount: '123.45', externalReference: randomUUID() }
  const created = await request(tx, { ...write.auth, method: 'POST', body: payment, status: 201, withHeaders: true })
  const location = tx + '/' + created.data.id
  assert.equal(new URL(created.headers.get('location')).pathname, location)
  assert.deepEqual(await request(location, read.auth), created.data)
  await request(location + '/cancellations', {
    ...write.auth,
    method: 'POST',
    body: { reason: 'CI' },
    status: 204,
  })
  await problem(location, 404, read.auth)
  await checkAdministration(request, problem, issue, {
    adminSession, memberSession, member, catalog, read, write, instrumentId,
  })
  for (const token of [read, write, catalog]) {
    await request(token.path, { method: 'DELETE', session: token.session, status: 204 })
    await problem('/api/v1/users/me', 401, { ...token.auth, session: token.session })
  }
  console.log('Published API, token scopes, ownership, write operations and revocation passed')
}
