import type { RouterConfig } from '@nuxt/schema'
import type { RouteRecordRaw } from 'vue-router'
import { pagePaths } from './shared/utils/page-paths.ts'

// Let Vue Router resolve bookmarks before checking the destination's access rules.
const redirects: RouteRecordRaw[] = [
  { path: '/settings', redirect: pagePaths.account },
  { path: '/analytics', redirect: pagePaths.performance },
  { path: '/admin', redirect: pagePaths.users },
  {
    path: '/portfolio',
    redirect: ({ hash }) => ({ path: pagePaths.positions, hash: hash === '#ergebnisse' ? '#results' : hash }),
  },
  {
    path: '/transaktionen',
    redirect: ({ query }) => {
      const { new: manual, import: csv, ...rest } = query
      if (manual === '1') rest.action = 'new'
      else if (csv === '1') rest.action = 'import'
      return { path: pagePaths.transactions, query: rest }
    },
  },
  { path: '/steuern', redirect: pagePaths.taxes },
  { path: '/analyse', redirect: pagePaths.performance },
  {
    path: '/jahresberichte',
    redirect: ({ query, hash }) => {
      const { jahr, ...rest } = query
      if (jahr !== undefined) rest.year = jahr
      return { path: pagePaths.annualReports, query: rest, hash: hash === '#jahresdetail' ? '#details' : hash }
    },
  },
  { path: '/einstellungen', redirect: pagePaths.account },
  { path: '/einstellungen/api-schluessel', redirect: pagePaths.apiKeys },
  { path: '/admin/benutzer', redirect: pagePaths.users },
  { path: '/admin/katalog', redirect: pagePaths.instruments },
  { path: '/admin/katalog/neu', redirect: pagePaths.newInstrument },
  {
    path: '/admin/katalog/:id/bearbeiten',
    redirect: ({ params }) => ({ path: pagePaths.editInstrument(String(params.id)) }),
  },
  {
    path: '/katalog',
    redirect: ({ query }) => {
      const { id, ...rest } = query
      const path = typeof id === 'string' && id ? pagePaths.editInstrument(id) : pagePaths.instruments
      return { path, query: rest }
    },
  },
  { path: '/admin/marktdaten', redirect: pagePaths.marketData },
  { path: '/admin/datenabrufe', redirect: pagePaths.dataSync },
  { path: '/admin/freigaben', redirect: pagePaths.instrumentMappings },
]

export default {
  routes: (routes) => [...routes, ...redirects],
} satisfies RouterConfig
