import type { AccessToken, Role, TokenLifetime } from '../../../shared/api/generated/stockify'

export type KeyFilter = 'all' | 'active' | 'expired'

export const keyLifetimes: { label: string; value: TokenLifetime }[] = [
  { label: '7 Tage', value: 'P7D' },
  { label: '30 Tage', value: 'P30D' },
  { label: '90 Tage', value: 'P90D' },
  { label: '1 Jahr', value: 'P1Y' },
  { label: '3 Jahre', value: 'P3Y' },
  { label: '5 Jahre', value: 'P5Y' },
  { label: 'Unbegrenzt', value: 'UNLIMITED' },
]

export function keyExpiry(key: AccessToken) {
  return key.expiresAt === null ? Infinity : Date.parse(key.expiresAt)
}

export function keyList(keys: AccessToken[], now: number, filter: KeyFilter, search: string) {
  const term = search.trim().toLocaleLowerCase('de')
  const rows = keys.map((key) => ({ key, expired: keyExpiry(key) <= now }))
  const expired = rows.filter((row) => row.expired).length
  const visible = rows.filter(({ key, expired }) => {
    if (filter !== 'all' && expired !== (filter === 'expired')) return false
    return key.name.toLocaleLowerCase('de').includes(term) || key.id.toLowerCase().includes(term)
  })
  return { visible, counts: { all: rows.length, active: rows.length - expired, expired } }
}

export function keyRole(owner: Role | undefined, adminRequested: boolean): Role {
  return owner === 'ADMIN' && adminRequested ? 'ADMIN' : 'USER'
}

export function estimatedExpiry(lifetime: TokenLifetime, now: Date) {
  if (lifetime === 'UNLIMITED') return null
  const date = new Date(now)
  const count = Number(lifetime.slice(1, -1))
  if (lifetime.endsWith('D')) date.setUTCDate(date.getUTCDate() + count)
  else {
    const month = date.getUTCMonth()
    date.setUTCFullYear(date.getUTCFullYear() + count)
    if (date.getUTCMonth() !== month) date.setUTCDate(0)
  }
  return date
}
