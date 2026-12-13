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
  const name = path.replace(/\/+$/, '')
  return name === '/login' || name === '/register'
}

export function isAdminPage(path: string) {
  return /^\/admin(?:[/?#]|$)/i.test(path)
}

export function isSettingsPage(path: string) {
  return /^\/einstellungen(?:[/?#]|$)/i.test(path) || isAdminPage(path)
}

const personal = {
  title: 'PERSÖNLICH',
  items: [
    { title: 'Konto & Sicherheit', path: '/einstellungen', icon: 'i-lucide-shield-user' },
    { title: 'API-Schlüssel', path: '/einstellungen/api-schluessel', icon: 'i-lucide-key-round' },
  ],
}
const admin = {
  title: 'ADMIN',
  items: [
    { title: 'Benutzer', path: '/admin/benutzer', icon: 'i-lucide-users' },
    { title: 'Instrumentenkatalog', path: '/admin/katalog', icon: 'i-lucide-library' },
    { title: 'Import & Export', path: '/admin/import-export', icon: 'i-lucide-arrow-right-left' },
    { title: 'Splits & Wechselkurse', path: '/admin/marktdaten', icon: 'i-lucide-ratio' },
    { title: 'Datenabrufe', path: '/admin/datenabrufe', icon: 'i-lucide-refresh-cw' },
    { title: 'Zuordnungen', path: '/admin/freigaben', icon: 'i-lucide-list-checks' },
  ],
}

export function settingsNavigation(role?: Role) {
  return role === 'ADMIN' ? [personal, admin] : [personal]
}
