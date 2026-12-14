import assert from 'node:assert/strict'
import { readdirSync } from 'node:fs'
import test from 'node:test'
import { createMemoryHistory, createRouter } from 'vue-router'
import routerOptions from '../app/router.options.ts'
import { pagePaths } from '../app/shared/utils/page-paths.ts'
import { authReturnPath, isAdminPage } from '../app/features/auth/utils/auth-navigation.ts'

// Exercise the actual redirects against the file-based page tree without mounting the UI.
const pages = readdirSync(new URL('../app/pages/', import.meta.url), { recursive: true })
  .filter((file) => file.endsWith('.vue'))
  .map((file) => ({
    path:
      '/' +
      file
        .replaceAll('\\', '/')
        .replace(/\.vue$/, '')
        .replace(/(^|\/)index$/, '')
        .replace('[id]', ':id'),
    component: {},
  }))

test('navigation links resolve to real pages and encode instrument IDs once', () => {
  const router = createRouter({ history: createMemoryHistory(), routes: pages })
  for (const link of Object.values(pagePaths)) {
    const path = typeof link === 'function' ? link('aB/c+?#') : link
    const location = router.resolve(path)
    assert.equal(location.matched.length, 1, path)
    if (typeof link === 'function') assert.equal(location.params.id, 'aB/c+?#')
  }
  assert.equal(pagePaths.editInstrument('aB/c+?#'), '/admin/instruments/aB%2Fc%2B%3F%23/edit')
  assert.equal(pagePaths.researchInstrument('aB/c+?#'), '/research/aB%2Fc%2B%3F%23')
})

test('section roots lead to the default page', async () => {
  const router = createRouter({ history: createMemoryHistory(), routes: routerOptions.routes(pages) })
  const bookmarks = {
    '/portfolio': '/portfolio/positions',
    '/settings': '/settings/account',
    '/analytics': '/analytics/performance',
    '/admin': '/admin/users',
  }
  for (const [from, to] of Object.entries(bookmarks)) {
    await router.push(from)
    const result = router.currentRoute.value
    assert.equal(result.fullPath, to, from)
    assert.equal(result.matched.length, 1, from)
    if (from.startsWith('/admin')) assert.ok(isAdminPage(result.path))
    assert.equal(authReturnPath(result.fullPath), to)
  }
})

test('login return paths keep English URLs and reject external destinations and login loops', () => {
  const report = '/analytics/annual-reports?year=2025#details'
  assert.equal(authReturnPath(report), report)
  for (const invalid of ['https://example.test', '//example.test', '/LOGIN/', '/register?redirect=/']) {
    assert.equal(authReturnPath(invalid), '/')
  }
})
