import assert from 'node:assert/strict'
import { test } from 'node:test'
import { readonly, ref } from 'vue'
import { useAuth, type AuthUser } from '../app/features/auth/composables/useAuth.ts'

test('switches after confirmation, keeps the display currency and ignores stale session checks', async (t) => {
  const first: AuthUser = { id: 'one', email: 'user@example.test', role: 'USER', portfolioId: 'original' }
  const probe = Promise.withResolvers<AuthUser>()
  const selection = Promise.withResolvers<void>()
  const writes: unknown[] = []
  const globals = {
    useNuxtApp: () => ({}),
    useApiBase: () => '',
    useState: (key: string, init: () => unknown) => ref(key === 'authenticated-stockify-user' ? first : init()),
    readonly,
    $fetch: {
      create: () => (path: string, options: { method: string; body?: unknown }) => {
        if (path === '/api/v1/users/me') return probe.promise
        assert.equal(path, '/api/v1/users/me/portfolio')
        assert.equal(options.method, 'PUT')
        writes.push(options.body)
        if (writes.length > 1) return Promise.reject({ statusCode: 400 })
        return selection.promise
      },
    },
  }
  for (const [key, value] of Object.entries(globals)) {
    const previous = Object.getOwnPropertyDescriptor(globalThis, key)
    Object.defineProperty(globalThis, key, { configurable: true, value })
    t.after(() => {
      if (previous) Object.defineProperty(globalThis, key, previous)
      else Reflect.deleteProperty(globalThis, key)
    })
  }
  const auth = useAuth()
  const pending = auth.checkSession(true)
  const switching = auth.selectPortfolio('second', 'USD')
  assert.equal(auth.user.value?.portfolioId, 'original')
  selection.resolve()
  await switching
  assert.deepEqual(writes, [{ portfolioId: 'second', displayCurrency: 'USD' }])
  assert.equal(auth.user.value?.portfolioId, 'second')
  probe.resolve(first)
  await pending
  assert.equal(auth.user.value?.portfolioId, 'second')
  await assert.rejects(auth.selectPortfolio('inaccessible', null))
  assert.equal(auth.user.value?.portfolioId, 'second')
})
