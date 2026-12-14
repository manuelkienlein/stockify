import type { RouterConfig } from '@nuxt/schema'
import type { RouteRecordRaw } from 'vue-router'
import { pagePaths } from './shared/utils/page-paths.ts'

const redirects: RouteRecordRaw[] = [
  { path: '/settings', redirect: pagePaths.account },
  { path: '/analytics', redirect: pagePaths.performance },
  { path: '/admin', redirect: pagePaths.users },
  { path: '/portfolio', redirect: pagePaths.positions },
]

export default {
  routes: (routes) => [...routes, ...redirects],
} satisfies RouterConfig
