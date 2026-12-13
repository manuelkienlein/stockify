import type { CatalogExchangeData as Dataset } from '../../../shared/api/generated/stockify'

export const datasets = {
  PRICES: 'Tageskurse',
  INSTRUMENTS: 'Instrumente',
  REPORTS: 'Finanzberichte',
  ORGANIZATIONS: 'Organisationen',
  VALUATIONS: 'Bewertungen',
  SPLITS: 'Aktiensplits',
  FX_RATES: 'Wechselkurse',
  COUNTRIES: 'Länder',
  CURRENCIES: 'Währungen',
  SECTORS: 'Sektoren',
  INDUSTRIES: 'Branchen',
  EXCHANGES: 'Handelsplätze',
  PROVIDERS: 'Datenanbieter',
} satisfies Record<Dataset, string>

export const allDatasets = Object.keys(datasets) as Dataset[]
const marketData: Dataset[] = ['PRICES', 'REPORTS', 'VALUATIONS', 'SPLITS', 'FX_RATES']
export const datasetGroups = [
  { label: 'Marktdaten', parts: marketData },
  { label: 'Stammdaten', parts: allDatasets.filter((part) => !marketData.includes(part)) },
]

/** Toggle all matches while preserving selections outside a group or search. */
export function toggleMatches<T extends string>(selected: T[], matches: T[]): T[] {
  const next = new Set(selected)
  const remove = matches.every((id) => next.has(id))
  for (const id of matches) {
    if (remove) next.delete(id)
    else next.add(id)
  }
  return [...next]
}

export function exportFormat(parts: Dataset[], zipSingle: boolean) {
  return parts.length > 1 || zipSingle ? 'zip' : 'csv'
}

export function importTotals(rows: { added: number; updated: number; skipped: number }[]) {
  const total = { added: 0, updated: 0, skipped: 0 }
  for (const row of rows) {
    total.added += row.added
    total.updated += row.updated
    total.skipped += row.skipped
  }
  return total
}

export function fileSize(bytes: number) {
  if (bytes < 1024) return bytes + ' B'
  const mib = bytes >= 1024 * 1024
  const size = bytes / (mib ? 1024 * 1024 : 1024)
  return size.toLocaleString('de-DE', { maximumFractionDigits: 1 }) + (mib ? ' MiB' : ' KiB')
}
