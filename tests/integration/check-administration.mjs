import assert from 'node:assert/strict'
import { randomBytes, randomUUID } from 'node:crypto'

// Only called by smoke-test.mjs with isolated accounts in a disposable database.
export async function checkAdministration(request, problem, issue, { memberSession, member, adminKey, standard, memberKey, instrumentId }) {
  const users = '/api/v1/users'
  const admin = await request(users + '/me')
  const auth = adminKey.auth
  const tag = randomUUID()
  const credentials = { email: 'temp-' + tag + '@example.test', password: randomBytes(24).toString('hex') }
  for (const denied of [{ session: memberSession }, standard.auth, memberKey.auth]) {
    await problem(users, 403, denied)
    await problem(users, 403, { ...denied, method: 'POST', body: credentials })
  }
  await problem(users, 401, { session: null, method: 'POST', body: credentials })
  await problem(users + '/me/password', 403, { ...auth, method: 'PUT', body: {} })
  await problem(users + '/me/access-tokens', 403, auth)
  await problem(users + '/' + admin.id, 403, { ...auth, method: 'DELETE' })
  await problem(users + '/' + admin.id, 403, { ...auth, method: 'PUT', body: { email: admin.email, role: 'USER' } })
  await problem(users + '/' + member.id, 409, { ...auth, method: 'DELETE' })
  assert.deepEqual(await request(users + '/me', { session: memberSession }), member)

  const created = await request(users, { method: 'POST', body: credentials, status: 201, withHeaders: true })
  const temp = created.data
  const path = users + '/' + temp.id
  assert.equal(new URL(created.headers.get('location')).pathname, path)
  assert.equal(created.headers.has('set-cookie'), false)
  assert.deepEqual(await request(users + '/me'), admin)
  assert.deepEqual(Object.keys(temp).sort(), ['email', 'id', 'portfolioId', 'role'])
  assert.equal(temp.role, 'USER')
  const search = users + '?q=' + tag.toUpperCase()
  assert.deepEqual(await request(search + '&role=USER&limit=1', auth), [temp])
  assert.deepEqual(await request(search + '&role=ADMIN', auth), [])
  assert.deepEqual(await request(users + '?q=%25', auth), [])
  assert.deepEqual(await request(path, auth), temp)
  assert.ok((await request(users + '?limit=1000', auth)).some((user) => user.id === temp.id))
  await problem(users, 409, { ...auth, method: 'POST', body: credentials })
  const login = await request('/api/v1/sessions', {
    session: null, method: 'POST', body: credentials, status: 201, withHeaders: true,
  })
  const session = login.headers.get('set-cookie').split(';')[0]
  const personal = await issue(session)
  // Inbox contents are removed with the account and do not block deletion of an unused portfolio.
  await request(path + '/notifications', {
    ...auth, method: 'POST', status: 201, body: { type: 'MESSAGE', title: 'Welcome', body: 'Test' },
  })
  const updated = { email: 'changed-' + tag + '@example.test', role: 'ADMIN' }
  assert.deepEqual(await request(path, { ...auth, method: 'PUT', body: updated }), { ...temp, ...updated })
  assert.deepEqual(await request(path), { ...temp, ...updated })
  await problem(users + '/me', 401, { session })
  await problem(users + '/me', 401, personal.auth)
  await request(path, { ...auth, method: 'DELETE', status: 204 })
  await problem(path, 404, auth)

  const base = '/api/v1/catalog/'
  const key = tag.slice(0, 8).toUpperCase()
  const fixtures = [
    ['currencies', { code: 'XQX', name: 'Test currency', symbol: 'X' }],
    ['countries', { code: 'XZ', name: 'Country ' + tag }],
    ['sectors', { code: 'S_' + key, name: 'Sector ' + tag }],
    ['industries', { code: 'I_' + key, name: 'Industry ' + tag, sectorCode: 'S_' + key }],
    ['providers', { code: 'P_' + key, name: 'Provider ' + tag }],
    ['exchanges', { code: 'X_' + key, name: 'Exchange ' + tag, mic: key.slice(0, 4) }],
  ]
  const post = async (collection, body, id) => {
    const result = await request(base + collection, { ...auth, method: 'POST', status: 201, withHeaders: true, body })
    const location = base + collection + '/' + (id ?? result.data.id)
    assert.equal(new URL(result.headers.get('location')).pathname, location)
    assert.deepEqual(await request(location, memberKey.auth), result.data)
    return { location, data: result.data }
  }
  const remove = (location) => request(location, { ...auth, method: 'DELETE', status: 204 })
  const blocked = (location) => problem(location, 409, { ...auth, method: 'DELETE' })
  for (const [collection, body] of fixtures) {
    await problem(base + collection, 403, { ...memberKey.auth, method: 'POST', body })
    const { location, data } = await post(collection, body, body.code)
    assert.deepEqual(data, body)
    assert.ok((await request(base + collection, memberKey.auth)).some((entry) => entry.code === body.code))
    await problem(base + collection, 409, { ...auth, method: 'POST', body })
    await problem(location, 400, { ...auth, method: 'PUT', body: { ...body, code: 'INVALID' } })
    const replacement = { ...body, name: body.name + ' edited' }
    assert.deepEqual(await request(location, { ...auth, method: 'PUT', body: replacement }), replacement)
    assert.deepEqual(await request(location, memberKey.auth), replacement)
  }
  await blocked(base + 'sectors/S_' + key)
  const company = { name: 'Organization ' + tag, countryCode: 'XZ', industryCode: 'I_' + key, secCik: '9876543210' }
  const org = await post('organizations', company)
  assert.ok((await request(base + 'organizations', memberKey.auth)).some((entry) => entry.id === org.data.id))
  assert.equal(org.data.industryCode, company.industryCode)
  assert.equal(org.data.countryCode, company.countryCode)
  await blocked(base + 'countries/XZ')
  await blocked(base + 'industries/I_' + key)
  const id = 'crud-' + tag
  const instrument = { id, kind: 'ETF', name: 'Test ' + tag, currency: 'XQX', symbol: 'TEST' }
  const profile = { instrument, issuerId: org.data.id, benchmark: 'Test benchmark' }
  const security = await post('instruments', profile, id)
  const page = await request(base + 'instruments?q=' + id + '&limit=1', memberKey.auth)
  assert.equal(page.total, 1)
  assert.deepEqual(page.items, [security.data])
  await blocked(base + 'currencies/XQX')
  await blocked(org.location)
  assert.deepEqual(await request(org.location, memberKey.auth), org.data)
  const renamed = { ...company, name: 'Renamed ' + tag }
  await request(org.location, { ...auth, method: 'PUT', body: renamed })
  await request(security.location, { ...auth, method: 'PUT', status: 204, body: { ...profile, benchmark: 'Edited' } })
  const edited = await request(security.location, memberKey.auth)
  assert.equal(edited.issuer, renamed.name)
  assert.equal(edited.industry, 'Industry ' + tag + ' edited')
  assert.equal(edited.benchmark, 'Edited')
  const inUse = base + 'instruments/' + instrumentId
  const before = await request(inUse, memberKey.auth)
  await blocked(inUse)
  assert.deepEqual(await request(inUse, memberKey.auth), before)
  await remove(security.location)
  await remove(org.location)
  await problem(security.location, 404, memberKey.auth)
  await problem(org.location, 404, memberKey.auth)
  for (const [collection, { code }] of fixtures.toReversed()) {
    const location = base + collection + '/' + code
    await remove(location)
    await problem(location, 404, memberKey.auth)
  }
  console.log('User and catalog CRUD, access isolation, revocation and reference protection passed')
}
