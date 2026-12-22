import type { CatalogSelection, MarketDataSelection, MarketDataset } from '../../../shared/api/generated/stockify'
import type { Asset } from '../../../shared/domain/portfolio-data'

export const datasets: Record<MarketDataset, string> = {
  ALL: 'Alle Daten',
  CATALOG: 'Stammdaten',
  PRICES: 'Kurse und Splits',
  SPLITS: 'Nur Splits',
  REPORTS: 'Finanzberichte',
  FX: 'Wechselkurse',
}
export const groups = { instruments: 'Instrumente', pairs: 'Wechselkurse', currencies: 'Währungen' }
export type Group = keyof typeof groups
export type RemoteRow = {
  key: string
  category: Group
  name: string
  detail: string
  pending?: boolean
  portfolio?: boolean
  local?: boolean
  disabled?: string
  kind?: string
}
export const kinds: Record<string, string> = {
  STOCK: 'Aktie',
  CRYPTO: 'Krypto',
  ETF: 'ETF',
  BOND_ETF: 'Anleihen-ETF',
  FUND: 'Fonds',
  ETC: 'ETC',
}
export function catalogRows(data: CatalogSelection, assets: Pick<Asset, 'isin' | 'category' | 'symbol'>[]) {
  const held = new Set(assets.map((a) => a.isin || (a.category === 'Krypto' ? 'crypto:' + a.symbol.toUpperCase() : '')))
  const local = new Set(data.local),
    pending = new Set(data.pending)
  const instruments: RemoteRow[] = data.catalog.instruments.map((i) => ({
    key: i.key,
    category: 'instruments',
    name: i.name,
    detail: [kinds[i.kind] || i.kind, i.symbol, i.currency].filter(Boolean).join(' · '),
    pending: pending.has(i.key),
    portfolio: held.has(i.key),
    local: local.has(i.key),
    kind: i.kind,
    disabled: i.currency ? undefined : 'Notierung oder Bericht fehlt',
  }))
  const pairs: RemoteRow[] = data.catalog.pairs.map((p) => ({
    key: p.pair,
    category: 'pairs',
    name: p.pair.replace('/', ' / '),
    detail: p.rate
      ? [p.rate, p.date, p.source === 'ECB' ? 'EZB' : p.source].join(' · ')
      : 'EZB · Noch kein Kurs verfügbar',
    disabled: p.source === 'ECB' ? undefined : 'Manueller Kurs im Dienst',
  }))
  const currencies: RemoteRow[] = data.catalog.currencies.map((c) => ({
    key: c.code,
    category: 'currencies',
    name: c.name || c.code,
    detail: c.fxEnabled ? 'EZB-Abruf aktiv' : 'Währungsstammdaten',
  }))
  return { instruments, pairs, currencies }
}
export function eligibleGroup(group: Group, dataset: MarketDataset) {
  if (dataset === 'ALL') return true
  if (dataset === 'FX') return group === 'pairs'
  return group === 'instruments' || (dataset === 'CATALOG' && group === 'currencies')
}
export function suitable(row: RemoteRow, dataset: MarketDataset) {
  if (row.disabled || !eligibleGroup(row.category, dataset)) return false
  if (dataset === 'SPLITS') return !row.key.startsWith('crypto:')
  if (dataset === 'REPORTS') return row.kind === 'STOCK'
  return true
}
export function selection(dataset: MarketDataset, rows: RemoteRow[], all = false) {
  const result: MarketDataSelection = { dataset, all, instruments: [], pairs: [], currencies: [] }
  if (!all) for (const row of rows) if (suitable(row, dataset)) result[row.category].push(row.key)
  return result
}
export function selectedKeys(scope: MarketDataSelection) {
  return new Set([...scope.instruments, ...scope.pairs, ...scope.currencies])
}

export function instrumentKey(instrument: { isin: string | null; kind: string; symbol: string }) {
  return instrument.isin || (instrument.kind === 'CRYPTO' ? 'crypto:' + instrument.symbol.toUpperCase() : '')
}

export function subscriptionKeys(scope: MarketDataSelection, rows: RemoteRow[]) {
  return selectedKeys(scope.all ? selection(scope.dataset, rows) : scope)
}

// A one-off filter never changes the subscription. Only expand "all" to the
// current catalog when an exclusion cannot be represented by that setting.
export function updateSubscription(
  current: MarketDataSelection,
  catalog: RemoteRow[],
  changed: RemoteRow[] | 'all',
  enabled: boolean,
): MarketDataSelection {
  if (changed === 'all') return selection('ALL', [], enabled)
  if (current.all && enabled && current.dataset === 'ALL') return current
  const base = current.all ? selection(current.dataset, catalog) : current
  const result = selection(enabled ? 'ALL' : current.dataset, [])
  for (const group of Object.keys(groups) as Group[]) {
    const keys = new Set(base[group])
    for (const row of changed) {
      if (row.category !== group) continue
      if (!enabled) keys.delete(row.key)
      else if (!row.disabled) keys.add(row.key)
    }
    result[group] = [...keys].sort()
  }
  return result
}
