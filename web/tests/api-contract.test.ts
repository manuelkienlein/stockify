import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import { operations } from '../app/shared/api/generated/stockify.ts'
import { apiPath } from '../app/shared/api/http.ts'

type Operation = { operationId: string; deprecated?: boolean; responses: Record<string, unknown> }
const contract = JSON.parse(
  readFileSync(new URL('../../core/src/main/resources/META-INF/openapi.json', import.meta.url), 'utf8'),
) as {
  paths: Record<string, Record<string, Operation>>
}

test('the web client only uses current operations and documents each success status', () => {
  for (const [path, methods] of Object.entries(contract.paths)) {
    for (const [method, operation] of Object.entries(methods)) {
      const expected = operation.deprecated ? undefined : { method: method.toUpperCase(), path }
      assert.deepEqual(operations[operation.operationId as keyof typeof operations], expected)
      assert.ok(Object.keys(operation.responses).some((status) => /^2\d\d$/.test(status)))
    }
  }
})

test('generated route templates encode each path segment and reject missing identifiers', () => {
  assert.equal(
    apiPath('getTransaction', { portfolioId: 'my-depot', transactionId: 'abc/def?x=y' }),
    '/api/v1/portfolios/my-depot/transactions/abc%2Fdef%3Fx%3Dy',
  )
  for (const id of ['', '.', '..']) assert.throws(() => apiPath('getInstrumentProfile', { id }), /Invalid API path/)
  assert.equal(apiPath('getCurrentUser', undefined), '/api/v1/users/me')
})

test('self-registration, login and admin provisioning are separate operations', () => {
  assert.equal(operations.createSession.path, '/api/v1/sessions')
  assert.equal(operations.createRegistration.path, '/api/v1/registrations')
  assert.equal(operations.createUser.path, '/api/v1/users')
  assert.equal(apiPath('getUser', { userId: 'example' }), '/api/v1/users/example')
  assert.ok(
    Object.values(contract.paths)
      .flatMap(Object.values)
      .every((operation) => !operation.deprecated),
  )
})

test('managed collections expose the full set of CRUD operations', () => {
  for (const [collection, id] of [
    ['users', 'userId'],
    ['portfolios', 'portfolioId'],
    ['catalog/organizations', 'id'],
    ['catalog/instruments', 'id'],
    ...['currencies', 'countries', 'sectors', 'industries', 'providers', 'exchanges'].map((name) => [
      'catalog/' + name,
      'code',
    ]),
  ]) {
    const path = '/api/v1/' + collection
    const methods = contract.paths[path]!
    const item = contract.paths[path + '/{' + id + '}']!
    assert.deepEqual(Object.keys(methods).sort(), ['get', 'post'])
    assert.deepEqual(Object.keys(item).sort(), ['delete', 'get', 'put'])
    assert.ok(methods.post!.responses['201'])
    assert.ok(item.delete!.responses['204'])
    assert.ok(item.delete!.responses['409'])
  }
})

test('instrument creation, synchronization and cancellations have one API each', () => {
  assert.deepEqual(Object.keys(contract.paths['/api/v1/instruments']!), ['get'])
  assert.deepEqual(Object.keys(contract.paths['/api/v1/portfolios/{portfolioId}/transactions/{transactionId}']!), [
    'get',
  ])
  assert.equal(operations.cancelTransaction.method, 'POST')
  assert.equal(operations.getInstrumentSyncStatus.path, operations.createInstrumentSyncRun.path)
  assert.ok(!Object.keys(contract.paths).some((path) => path.endsWith('/market-sync')))
})
