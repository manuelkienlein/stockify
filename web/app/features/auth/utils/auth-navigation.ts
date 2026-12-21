import { pagePaths } from '../../../shared/utils/page-paths.ts'
import type { Role } from '../../../shared/api/generated/stockify'

const appOrigin = 'https://stockify.local'

export function authReturnPath(value: unknown): string {
  if (
    typeof value !== 'string' ||
    !value.startsWith('/') ||
    value.startsWith('//') ||
    // eslint-disable-next-line no-control-regex -- reject control characters in user input
    /[\\\u0000-\u0020\u007f]/.test(value)
  )
    return '/'

  const url = new URL(value, appOrigin)
  if (url.origin !== appOrigin || isAuthPage(url.pathname)) return '/'

  return url.pathname + url.search + url.hash
}

export function isAuthPage(path: string) {
  const name = path.toLowerCase().replace(/\/+$/, '')
  return name === pagePaths.login || name === pagePaths.register
}

export function isAdminPage(path: string) {
  return /^\/admin(?:[/?#]|$)/i.test(path)
}

export function isSettingsPage(path: string) {
  return /^\/settings(?:[/?#]|$)/i.test(path) || isAdminPage(path)
}

export interface NavigationGroup {
  title: string
  items: { title: string; path: string; icon: string }[]
}

const personal = {
  title: 'PERSÖNLICH',
  items: [
    { title: 'Konto & Sicherheit', path: pagePaths.account, icon: 'i-lucide-shield-user' },
    { title: 'Depots', path: pagePaths.portfolios, icon: 'i-lucide-wallet' },
    { title: 'API-Schlüssel', path: pagePaths.apiKeys, icon: 'i-lucide-key-round' },
  ],
}
const admin = {
  title: 'ADMIN',
  items: [
    { title: 'Benutzer', path: pagePaths.users, icon: 'i-lucide-users' },
    { title: 'Instrumentenkatalog', path: pagePaths.instruments, icon: 'i-lucide-library' },
    { title: 'Import & Export', path: pagePaths.importExport, icon: 'i-lucide-arrow-right-left' },
    { title: 'Splits & Wechselkurse', path: pagePaths.marketData, icon: 'i-lucide-ratio' },
    { title: 'Datenabrufe', path: pagePaths.dataSync, icon: 'i-lucide-refresh-cw' },
    { title: 'Zuordnungen', path: pagePaths.instrumentMappings, icon: 'i-lucide-list-checks' },
  ],
}

export function settingsNavigation(role?: Role): NavigationGroup[] {
  return role === 'ADMIN' ? [personal, admin] : [personal]
}
