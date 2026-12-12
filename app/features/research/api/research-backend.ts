import { readPages, type Page } from '../../../shared/api/http.ts'
import type { PricePoint } from '../../../shared/domain/portfolio-data'
import type { Price as PriceRow, Fundamentals } from '../../../shared/api/generated/stockify'

export interface MarketQuotes {
  source: string
  currency: string
  points: PricePoint[]
}

type RequiredPeriod = 'periodEnd' | 'fiscalYear' | 'fiscalPeriod' | 'source' | 'currency'
export type FinancialPeriod = Pick<Fundamentals, RequiredPeriod> & {
  [K in Exclude<keyof Fundamentals, RequiredPeriod>]?: Fundamentals[K] | null
}

export interface FinancialSeries {
  key: string
  source: string
  currency: string
  periods: FinancialPeriod[]
}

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
  baseURL: string,
  id: string,
  resource: 'prices' | 'fundamentals',
  limit: number,
  signal: AbortSignal,
  currency?: string,
) {
  const path = `/api/v1/instruments/${encodeURIComponent(id)}/${resource}`
  return readPages<T>((offset) =>
    $fetch<Page<T>>(path, {
      baseURL,
      credentials: 'include',
      retry: 0,
      timeout: 20_000,
      signal,
      query: { offset, limit, currency, preferred: resource === 'prices' ? true : undefined },
    }),
  )
}

export async function fetchMarketQuotes(
  baseURL: string,
  id: string,
  signal: AbortSignal,
  preferredCurrency = 'EUR',
  valuationSource?: string,
  initialCurrency = 'EUR',
): Promise<MarketQuotes | null> {
  const preferred = await instrumentRows<PriceRow>(baseURL, id, 'prices', 200, signal, initialCurrency)
  const rows = preferred.length ? preferred : await instrumentRows<PriceRow>(baseURL, id, 'prices', 200, signal)
  const sources = [...groupBy(rows, (row) => `${row.currency}:${row.source}`).values()]
  sources.sort(
    (left, right) =>
      (valuationSource === 'MANUAL'
        ? 0
        : Number(right[0]?.source === valuationSource) - Number(left[0]?.source === valuationSource)) ||
      Number(right[0]?.currency === preferredCurrency) - Number(left[0]?.currency === preferredCurrency) ||
      (right.at(-1)?.date ?? '').localeCompare(left.at(-1)?.date ?? '') ||
      right.length - left.length,
  )
  const currency = sources[0]?.[0]?.currency
  if (!currency) return null

  // The backend selects a feed per day. Keep manual precedence for older servers.
  const byDate = new Map<string, PriceRow>()
  for (const row of rows) {
    if (row.currency === currency && (!byDate.has(row.date) || row.source === 'MANUAL')) byDate.set(row.date, row)
  }
  const selected = [...byDate.values()].sort((left, right) => left.date.localeCompare(right.date))
  const selectedSources = [...new Set(selected.map((row) => row.source))]

  return {
    source: selectedSources.map((source) => (source === 'MANUAL' ? 'Manuell' : source)).join(' · '),
    currency,
    points: selected.map((row) => ({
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

export async function fetchFinancialSeries(
  baseURL: string,
  id: string,
  signal: AbortSignal,
): Promise<FinancialSeries[]> {
  const rows = await instrumentRows<FinancialPeriod>(baseURL, id, 'fundamentals', 100, signal)
  return [...groupBy(rows, (row) => JSON.stringify([row.source, row.currency])).entries()]
    .flatMap(([key, periods]) => {
      const first = periods[0]
      return first
        ? [
            {
              key,
              source: first.source,
              currency: first.currency,
              periods: periods.sort(
                (a, b) => b.periodEnd.localeCompare(a.periodEnd) || a.fiscalPeriod.localeCompare(b.fiscalPeriod),
              ),
            },
          ]
        : []
    })
    .sort((a, b) => b.periods.length - a.periods.length || a.key.localeCompare(b.key))
}
