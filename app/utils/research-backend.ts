import type { PricePoint } from './portfolio-data'

type Decimal = string | number | null
interface PriceRow {
  date: string
  source: string
  currency: string
  open?: Decimal
  high?: Decimal
  low?: Decimal
  close: string | number
  volume?: Decimal
  recordedAt?: string | null
}

export interface MarketQuotes {
  source: string
  currency: string
  points: PricePoint[]
}

export interface FinancialPeriod {
  companyRevision?: string | null
  shareRevision?: string | null
  corrected?: boolean
  companyPublishedOn?: string | null
  sharePublishedOn?: string | null
  publishedOn?: string | null
  periodEnd: string
  fiscalYear: number
  fiscalPeriod: 'FY' | 'Q1' | 'Q2' | 'Q3' | 'Q4'
  source: string
  currency: string
  revenue?: Decimal
  operatingIncome?: Decimal
  netIncome?: Decimal
  eps?: Decimal
  bookValuePerShare?: Decimal
  dividendPerShare?: Decimal
  periodEndClose?: Decimal
  revenueGrowth?: Decimal
  operatingMargin?: Decimal
  netMargin?: Decimal
  freeCashFlowMargin?: Decimal
  priceBook?: Decimal
  dividendYield?: Decimal
  yearEndPe?: Decimal
  pe?: Decimal
  totalAssets?: Decimal
  freeCashFlow?: Decimal
}

export interface FinancialSeries {
  key: string
  source: string
  currency: string
  periods: FinancialPeriod[]
}

interface Page<T> { items: T[]; total: number }

function groupBy<T>(items: T[], keyFor: (item: T) => string) {
  const groups = new Map<string, T[]>()
  for (const item of items) {
    const key = keyFor(item)
    const group = groups.get(key)
    if (group) group.push(item)
    else groups.set(key, [item])
  }
  return groups
}

async function instrumentRows<T>(
  baseURL: string, id: string, resource: 'prices' | 'fundamentals', limit: number, signal: AbortSignal, currency?: string,
) {
  const items: T[] = []
  const path = `/api/v1/instruments/${encodeURIComponent(id)}/${resource}`
  while (true) {
    const page = await $fetch<Page<T>>(path, {
      baseURL, credentials: 'include', retry: 0, timeout: 20_000, signal, query: { offset: items.length, limit, currency, preferred: resource === 'prices' ? true : undefined },
    })
    items.push(...page.items)
    if (!page.items.length || items.length >= page.total) return items
  }
}

export async function fetchMarketQuotes(
  baseURL: string, id: string, signal: AbortSignal, preferredCurrency = 'EUR', valuationSource?: string, initialCurrency = 'EUR',
): Promise<MarketQuotes | null> {
  const preferred = await instrumentRows<PriceRow>(baseURL, id, 'prices', 200, signal, initialCurrency)
  const rows = preferred.length ? preferred : await instrumentRows<PriceRow>(baseURL, id, 'prices', 200, signal)
  const sources = [...groupBy(rows, row => `${row.currency}:${row.source}`).values()]
  sources.sort((left, right) =>
    (valuationSource === 'MANUAL' ? 0 : Number(right[0]?.source === valuationSource) - Number(left[0]?.source === valuationSource))
    || Number(right[0]?.currency === preferredCurrency) - Number(left[0]?.currency === preferredCurrency)
    || (right.at(-1)?.date ?? '').localeCompare(left.at(-1)?.date ?? '') || right.length - left.length)
  const currency = sources[0]?.[0]?.currency
  if (!currency) return null

  // The backend selects a feed per day. Keep manual precedence for older servers.
  const byDate = new Map<string, PriceRow>()
  for (const row of rows) {
    if (row.currency === currency && (!byDate.has(row.date) || row.source === 'MANUAL')) byDate.set(row.date, row)
  }
  const selected = [...byDate.values()].sort((left, right) => left.date.localeCompare(right.date))
  const selectedSources = [...new Set(selected.map(row => row.source))]

  return {
    source: selectedSources.map(source => source === 'MANUAL' ? 'Manuell' : source).join(' · '),
    currency,
    points: selected.map(row => ({
      date: row.date,
      source: row.source,
      recordedAt: row.recordedAt ?? undefined,
      hasOhlc: row.open != null && row.high != null && row.low != null,
      hasVolume: row.volume != null,
      open: Number(row.open ?? row.close),
      high: Number(row.high ?? row.close),
      low: Number(row.low ?? row.close),
      close: Number(row.close),
      volume: Number(row.volume ?? 0),
    })),
  }
}

export async function fetchFinancialSeries(baseURL: string, id: string, signal: AbortSignal): Promise<FinancialSeries[]> {
  const rows = await instrumentRows<FinancialPeriod>(baseURL, id, 'fundamentals', 100, signal)
  return [...groupBy(rows, row => JSON.stringify([row.source, row.currency])).entries()].flatMap(([key, periods]) => {
    const first = periods[0]
    return first ? [{
      key, source: first.source, currency: first.currency,
      periods: periods.sort((a, b) => b.periodEnd.localeCompare(a.periodEnd) || a.fiscalPeriod.localeCompare(b.fiscalPeriod)),
    }] : []
  }).sort((a, b) => b.periods.length - a.periods.length || a.key.localeCompare(b.key))
}
