import assert from 'node:assert/strict'
import { randomBytes, randomUUID } from 'node:crypto'

// Only called by smoke-test.mjs with isolated accounts in a disposable database.
export async function checkAdministration(request, problem, issue, { adminSession, memberSession, member, catalog, read, write, instrumentId }) {
  const users = '/api/v1/users'
  const admin = await request(users + '/me')
  const management = await issue(adminSession, 'USER_ADMIN')
  const userAuth = management.auth
  const tag = randomUUID()
  const credentials = { email: 'temp-' + tag + '@example.test', password: randomBytes(24).toString('hex') }
  for (const auth of [{ session: memberSession }, catalog.auth, read.auth, write.auth]) {
    await problem(users, 403, auth)
    await problem(users, 403, { ...auth, method: 'POST', body: credentials })
  }
  await problem(users, 401, { session: null, method: 'POST', body: credentials })
  await problem('/api/v1/portfolios', 403, userAuth)
  await problem('/api/v1/catalog/instruments', 403, userAuth)
  await problem(users + '/' + admin.id, 403, { ...userAuth, method: 'DELETE' })
  await problem(users + '/' + admin.id, 403, { ...userAuth, method: 'PUT', body: { email: admin.email, role: 'USER' } })
  await problem(users + '/' + member.id, 409, { ...userAuth, method: 'DELETE' })
  assert.deepEqual(await request(users + '/me', { session: memberSession }), member)

  const created = await request(users, { method: 'POST', body: credentials, status: 201, withHeaders: true })
  const temp = created.data
  const path = users + '/' + temp.id
  assert.equal(new URL(created.headers.get('location')).pathname, path)
  assert.equal(created.headers.has('set-cookie'), false)
  assert.deepEqual(await request(users + '/me'), admin)
  assert.deepEqual(Object.keys(temp).sort(), ['email', 'id', 'portfolioId', 'role'])
  assert.equal(temp.role, 'USER')
  assert.deepEqual(await request(path, userAuth), temp)
  assert.ok((await request(users + '?limit=1000', userAuth)).some((user) => user.id === temp.id))
  await problem(users, 409, { ...userAuth, method: 'POST', body: credentials })
  const login = await request('/api/v1/sessions', {
    session: null, method: 'POST', body: credentials, status: 201, withHeaders: true,
  })
  const session = login.headers.get('set-cookie').split(';')[0]
  const personal = await issue(session)
  const updated = { email: 'changed-' + tag + '@example.test', role: 'ADMIN' }
  assert.deepEqual(await request(path, { ...userAuth, method: 'PUT', body: updated }), { ...temp, ...updated })
  assert.deepEqual(await request(path), { ...temp, ...updated })
  await problem(users + '/me', 401, { session })
  await problem(users + '/me', 401, personal.auth)
  await request(path, { ...userAuth, method: 'DELETE', status: 204 })
  await problem(path, 404, userAuth)
  await request(management.path, { session: adminSession, method: 'DELETE', status: 204 })

  const base = '/api/v1/catalog/'
  const auth = catalog.auth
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
    assert.deepEqual(await request(location, read.auth), result.data)
    return { location, data: result.data }
  }
  const remove = (location) => request(location, { ...auth, method: 'DELETE', status: 204 })
  const blocked = (location) => problem(location, 409, { ...auth, method: 'DELETE' })
  for (const [collection, body] of fixtures) {
    await problem(base + collection, 403, { ...read.auth, method: 'POST', body })
    const { location, data } = await post(collection, body, body.code)
    assert.deepEqual(data, body)
    assert.ok((await request(base + collection, read.auth)).some((entry) => entry.code === body.code))
    await problem(base + collection, 409, { ...auth, method: 'POST', body })
    await problem(location, 400, { ...auth, method: 'PUT', body: { ...body, code: 'INVALID' } })
    const replacement = { ...body, name: body.name + ' edited' }
    assert.deepEqual(await request(location, { ...auth, method: 'PUT', body: replacement }), replacement)
    assert.deepEqual(await request(location, read.auth), replacement)
  }
  await blocked(base + 'sectors/S_' + key)
  const company = { name: 'Organization ' + tag, countryCode: 'XZ', industryCode: 'I_' + key, secCik: '9876543210' }
  const org = await post('organizations', company)
  assert.ok((await request(base + 'organizations', read.auth)).some((entry) => entry.id === org.data.id))
  assert.equal(org.data.industryCode, company.industryCode)
  assert.equal(org.data.countryCode, company.countryCode)
  await blocked(base + 'countries/XZ')
  await blocked(base + 'industries/I_' + key)
  const id = 'crud-' + tag
  const instrument = { id, kind: 'ETF', name: 'Test ' + tag, currency: 'XQX', symbol: 'TEST' }
  const profile = { instrument, issuerId: org.data.id, benchmark: 'Test benchmark' }
  const security = await post('instruments', profile, id)
  const page = await request(base + 'instruments?q=' + id + '&limit=1', read.auth)
  assert.equal(page.total, 1)
  assert.deepEqual(page.items, [security.data])
  await blocked(base + 'currencies/XQX')
  await blocked(org.location)
  assert.deepEqual(await request(org.location, read.auth), org.data)
  const renamed = { ...company, name: 'Renamed ' + tag }
  await request(org.location, { ...auth, method: 'PUT', body: renamed })
  await request(security.location, { ...auth, method: 'PUT', status: 204, body: { ...profile, benchmark: 'Edited' } })
  const edited = await request(security.location, read.auth)
  assert.equal(edited.issuer, renamed.name)
  assert.equal(edited.industry, 'Industry ' + tag + ' edited')
  assert.equal(edited.benchmark, 'Edited')
  const inUse = base + 'instruments/' + instrumentId
  const before = await request(inUse, read.auth)
  await blocked(inUse)
  assert.deepEqual(await request(inUse, read.auth), before)
  await remove(security.location)
  await remove(org.location)
  await problem(security.location, 404, read.auth)
  await problem(org.location, 404, read.auth)
  for (const [collection, { code }] of fixtures.toReversed()) {
    const location = base + collection + '/' + code
    await remove(location)
    await problem(location, 404, read.auth)
  }
  console.log('User and catalog CRUD, access isolation, revocation and reference protection passed')
}
