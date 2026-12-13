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

test('bookmarks redirect to English pages with the original context', async () => {
  const router = createRouter({ history: createMemoryHistory(), routes: routerOptions.routes(pages) })
  const bookmarks = {
    '/portfolio#ergebnisse': '/portfolio/positions#results',
    '/transaktionen?import=1': '/portfolio/transactions?action=import',
    '/transaktionen?new=1&source=app#link': '/portfolio/transactions?source=app&action=new#link',
    '/steuern': '/portfolio/taxes',
    '/analyse': '/analytics/performance',
    '/jahresberichte?jahr=2025#jahresdetail': '/analytics/annual-reports?year=2025#details',
    '/einstellungen': '/settings/account',
    '/einstellungen/api-schluessel?tab=a#key': '/settings/api-keys?tab=a#key',
    '/admin/benutzer': '/admin/users',
    '/admin/katalog': '/admin/instruments',
    '/admin/katalog/neu': '/admin/instruments/new',
    '/admin/katalog/aB%2Fc/bearbeiten?from=sync': '/admin/instruments/aB%2Fc/edit?from=sync',
    '/katalog?id=A%2BB&ref=app': '/admin/instruments/A%2BB/edit?ref=app',
    '/katalog': '/admin/instruments',
    '/admin/datenabrufe': '/admin/data-sync',
    '/admin/marktdaten': '/admin/market-data',
    '/admin/freigaben': '/admin/instrument-mappings',
    '/settings': '/settings/account',
    '/analytics': '/analytics/performance',
    '/admin': '/admin/users',
  }
  for (const [from, to] of Object.entries(bookmarks)) {
    await router.push(from)
    const result = router.currentRoute.value
    assert.equal(result.fullPath, to, from)
    assert.equal(result.matched.length, 1, from)
    if (from.startsWith('/admin') || from.startsWith('/katalog')) assert.ok(isAdminPage(result.path))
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
