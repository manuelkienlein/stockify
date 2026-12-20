import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'

// The smoke test provisions a new member. Its inbox starts empty even on a repeated run.
export async function checkNotifications(request, problem, { memberSession, member, adminKey, standard, memberKey }) {
  const inbox = '/api/v1/users/me/notifications'
  const count = inbox + '/unread-count'
  const recipient = '/api/v1/users/' + member.id + '/notifications'
  const session = { session: memberSession }
  const draft = { type: 'PRICE_ALERT', title: '  Kursziel erreicht  ', body: 'Test AG\n100 EUR' }
  const send = { method: 'POST', body: draft }
  const put = { method: 'PUT', status: 204 }
  const read = { method: 'PUT', body: { read: true } }
  await problem(inbox, 401, { session: null })
  await problem(count, 401, { session: null })
  await problem(recipient, 403, { ...send, csrf: false })
  for (const denied of [session, memberKey.auth, standard.auth]) {
    await problem(recipient, 403, { ...denied, ...send })
  }
  await problem('/api/v1/users/' + randomUUID() + '/notifications', 404, send)
  for (const invalid of [{ type: 'UNKNOWN' }, { title: '  ' }, { body: 'a'.repeat(4001) }]) {
    await problem(recipient, 400, { ...send, body: { ...draft, ...invalid } })
  }
  for (const query of ['limit=0', 'limit=101', 'offset=-1', 'unreadOnly=maybe']) {
    await problem(inbox + '?' + query, 400, session)
  }
  assert.deepEqual(await request(inbox, session), [])
  assert.equal(await request(count, memberKey.auth), 0)
  const first = await request(recipient, { ...send, status: 201 })
  assert.equal(first.readAt, null)
  assert.equal(first.title, draft.title.trim())
  assert.equal(first.body, draft.body)
  assert.equal(first.type, draft.type)
  assert.ok(Number.isFinite(Date.parse(first.createdAt)))
  const second = await request(recipient, { ...adminKey.auth, ...send, status: 201, body: { ...draft, type: 'SYSTEM' } })
  assert.deepEqual(await request(inbox + '?limit=1', memberKey.auth), [second])
  assert.deepEqual(await request(inbox + '?offset=1', session), [first])
  const item = inbox + '/' + first.id
  assert.ok(!(await request(inbox, adminKey.auth)).some(message => message.id === first.id))
  await problem(item, 404, { ...adminKey.auth, method: 'DELETE' })
  await problem(item + '/read', 404, read)
  await problem(item + '/read', 403, { ...session, ...read, csrf: false })
  await problem(item + '/read', 400, { ...session, ...read, body: {} })
  assert.equal(await request(count, session), 2)
  await request(item + '/read', { ...session, ...read, status: 204 })
  assert.equal(await request(count, session), 1)
  assert.deepEqual(await request(inbox + '?unreadOnly=true', session), [second])
  const marked = (await request(inbox, session))[1]
  assert.ok(Number.isFinite(Date.parse(marked.readAt)))
  await request(inbox + '/read', { ...memberKey.auth, ...put })
  assert.equal(await request(count, session), 0)
  assert.deepEqual((await request(inbox, session))[1], marked)
  await request(item + '/read', { ...session, ...put, body: { read: false } })
  assert.deepEqual(await request(inbox + '?unreadOnly=true', session), [first])
  await request(item, { ...memberKey.auth, method: 'DELETE', status: 204 })
  assert.equal(await request(count, session), 0)
  await problem(item + '/read', 404, { ...session, ...read })
  await request(inbox + '/' + second.id, { ...session, method: 'DELETE', status: 204 })
  assert.deepEqual(await request(inbox, session), [])
}
