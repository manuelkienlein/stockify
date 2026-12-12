import type { Asset, BookingDecimals, Transaction, TransactionDraft } from './portfolio-data'
import type { CsvPreview } from './transaction-csv'
import type { ApiAnnualComparison, ApiAnnualReport, ApiPortfolioHistory, ApiSummary } from './portfolio-api-model'


const apiTypes = {
  buy: 'BUY', sell: 'SELL', dividend: 'DIVIDEND', interest: 'INTEREST', deposit: 'DEPOSIT',
  withdrawal: 'WITHDRAWAL', fee: 'FEE', tax: 'TAX', taxRefund: 'TAX_REFUND', split: 'SPLIT',
} as const

const apiKinds = { Aktie: 'STOCK', ETF: 'ETF', 'Anleihen-ETF': 'BOND_ETF', Fonds: 'FUND', ETC: 'ETC', Krypto: 'CRYPTO' } as const
const transactionTypes = new Map(Object.entries(apiTypes).map(([local, api]) => [api, local as Transaction['type']]))
const instrumentKinds = new Map(Object.entries(apiKinds).map(([local, api]) => [api, local as Asset['category']]))

type Decimal = string | number

interface ApiEntry {
  id: string
  instrumentId?: string | null
  date: string
  timestamp?: string | null
  type: typeof apiTypes[keyof typeof apiTypes]
  quantity?: Decimal | null
  unitPrice?: Decimal | null
  amount: Decimal
  fee: Decimal
  source: 'MANUAL' | 'TRADE_REPUBLIC' | 'CSV'
  externalReference?: string | null
  corporateActionId?: string | null
  settlement?: Transaction['settlement'] | null
  note?: string | null
}

interface ApiInstrument {
  description?: string
  peTtm?: Decimal
  close?: Decimal
  quoteDate?: string
  quoteCurrency?: string
  id: string
  isin?: string | null
  symbol: string
  name: string
  kind: typeof apiKinds[keyof typeof apiKinds]
  sector?: string | null
  country?: string | null
  currency: string
}

interface ImportRecord {
  filename: string
  receivedAt: string
  source: 'TRADE_REPUBLIC' | 'CSV'
  added: number
}

interface Page<T> { items: T[]; total: number }

export interface ServerImportResult { pending: number; added: number; duplicates: number; conflicts: number }

function fromEntry(entry: ApiEntry): Transaction {
  const type = transactionTypes.get(entry.type)
  if (!type) throw new Error(`Unbekannter Buchungstyp in der API: ${entry.type}`)
  return {
    id: entry.id, assetId: entry.instrumentId ?? undefined, type, date: entry.date,
    ledgerId: entry.id,
    corporateActionId: entry.corporateActionId ?? undefined,
    settlement: entry.settlement ?? undefined,
    timestamp: entry.timestamp?.replace(/\+00:00$/, 'Z'),
    quantity: entry.quantity == null ? undefined : Number(entry.quantity),
    price: entry.unitPrice == null ? undefined : Number(entry.unitPrice),
    amount: Number(entry.amount), fee: Number(entry.fee),
    exactAmounts: {
      amount: String(entry.amount),
      fee: String(entry.fee),
      quantity: entry.quantity == null ? undefined : String(entry.quantity),
      unitPrice: entry.unitPrice == null ? undefined : String(entry.unitPrice),
    },
    source: entry.source === 'MANUAL' ? 'Manuell' : 'CSV',
    reference: entry.externalReference ?? undefined, note: entry.note ?? undefined,
  }
}

function fromInstrument(item: ApiInstrument): Asset {
  return {
    id: item.id, name: item.name, isin: item.isin ?? '', symbol: item.symbol,
    category: instrumentKinds.get(item.kind) ?? 'Fonds', country: item.country ?? '–', sector: item.sector ?? '–',
    pe: item.peTtm == null ? undefined : Number(item.peTtm), priceCurrency: item.quoteCurrency, priceDate: item.quoteDate,
    currency: item.currency, price: Number(item.close ?? 0), change: 0, priceSource: 'trade', color: '#6347eb',
    initials: item.name.slice(0, 2).toUpperCase(), description: item.description ?? '',
  }
}

function toEntry(row: TransactionDraft, reference = row.reference, exact?: BookingDecimals) {
  return {
    date: row.date, timestamp: row.timestamp, type: apiTypes[row.type], instrumentId: row.assetId || undefined,
    amount: exact?.amount ?? String(row.amount), fee: exact?.fee ?? String(row.fee),
    quantity: exact?.quantity ?? row.quantity?.toString(), unitPrice: exact?.unitPrice ?? row.price?.toString(),
    currency: 'EUR', externalReference: reference, note: row.note,
  }
}

function toInstrument(asset: Asset): ApiInstrument {
  return {
    id: asset.id, isin: asset.isin || undefined, symbol: asset.symbol, name: asset.name,
    kind: apiKinds[asset.category], currency: asset.currency,
    sector: asset.sector === '–' ? undefined : asset.sector, country: asset.country === '–' ? undefined : asset.country,
  }
}

async function withImportReferences({ rows, exactAmounts, existingEntryIds }: CsvPreview) {
  const counts = new Map<string, number>()
  return Promise.all(rows.map(async (row, index) => {
    const exact = exactAmounts?.[index] ?? row.exactAmounts
    const existingEntryId = existingEntryIds?.[index]
    if (row.reference || existingEntryId) {
      return { ...toEntry(row, row.reference, exact), existingEntryId }
    }
    // Keep references generated for generic files compatible with previous imports.
    const key = JSON.stringify([row.date, row.timestamp ?? '', row.type, row.assetId ?? '', row.quantity ?? '', row.price ?? '', row.amount, row.fee])
    const occurrence = (counts.get(key) ?? 0) + 1
    counts.set(key, occurrence)
    const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(key))
    const hex = Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, '0')).join('')
    return toEntry(row, `csv:${hex}:${occurrence}`, exact)
  }))
}

export function stockifyApi(baseURL: string, activePortfolio?: () => string | undefined) {
  const request = $fetch.create({
    baseURL, retry: 0, timeout: 20_000, credentials: 'include',
    headers: { 'X-Stockify-Request': '1' },
  })

  function portfolioPath() {
    const id = activePortfolio?.()
    if (!id) throw new Error('Das angemeldete Depot ist nicht verfügbar.')
    return `/api/v1/portfolios/${encodeURIComponent(id)}`
  }

  async function allPages<T>(path: string) {
    const items: T[] = []
    while (true) {
      const page = await request<Page<T>>(path, { query: { offset: items.length, limit: 200 } })
      items.push(...page.items)
      if (!page.items.length || items.length >= page.total) return items
    }
  }

  async function catalog() {
    return (await allPages<ApiInstrument>('/api/v1/instruments')).map(fromInstrument)
  }

  async function submitImport(preview: CsvPreview, filename: string, previewOnly = false, uploadId?: string) {
    const rows = await withImportReferences(preview)
    const native = preview.format === 'trade-republic' || (rows.length > 0 && rows.every(row => row.externalReference?.startsWith('tr:')))
    return request<ServerImportResult>(`${portfolioPath()}/imports${previewOnly ? '/preview' : ''}`, {
      method: 'POST', body: { filename, uploadId, source: native ? 'TRADE_REPUBLIC' : 'CSV', instruments: preview.assets.map(toInstrument), transactions: rows },
    })
  }

  return {
    catalog,
    async health() {
      const health = await request<{ status: string }>('/q/health/ready', { timeout: 3000 })
      return health.status === 'UP'
    },
    async snapshot() {
      const [instruments, entries, watchlist, imports] = await Promise.all([
        catalog(),
        allPages<ApiEntry>(`${portfolioPath()}/transactions`),
        request<string[]>(`${portfolioPath()}/watchlist`),
        request<ImportRecord[]>(`${portfolioPath()}/imports`),
      ])
      const latest = imports.find(batch => batch.source === 'TRADE_REPUBLIC' && batch.added > 0)
      return {
        assets: instruments, transactions: entries.map(fromEntry), watchlist,
        lastImport: latest ? { date: latest.receivedAt, filename: latest.filename, added: latest.added } : null,
      }
    },
    summary() {
      return request<ApiSummary>(`${portfolioPath()}/summary`, { cache: 'no-store' })
    },
    annualComparison(signal?: AbortSignal) {
      return request<ApiAnnualComparison[]>(`${portfolioPath()}/reports`, { signal })
    },
    annualReport(year: number, signal?: AbortSignal) {
      return request<ApiAnnualReport>(`${portfolioPath()}/reports/${year}`, { signal })
    },
    history(from: string, to: string, signal?: AbortSignal) {
      return request<ApiPortfolioHistory>(`${portfolioPath()}/history`, { query: { from, to }, signal })
    },
    saveManualPrice(instrumentId: string, currency: string, price: { date: string; close: string; recordedAt?: string }) {
      return request<{ upserted: number }>(`/api/v1/instruments/${encodeURIComponent(instrumentId)}/prices`, {
        method: 'POST', body: { source: 'MANUAL', currency, prices: [price] },
      })
    },
    archiveUpload(file: File) {
      return request<{ id: string }>(portfolioPath() + '/imports/upload', {
        method: 'POST', query: { filename: file.name }, headers: { 'Content-Type': 'application/octet-stream' }, body: file,
      })
    },
    submitImport,
    async add(row: TransactionDraft) {
      const path = `${portfolioPath()}/transactions`
      const booking = toEntry(row, row.reference, row.exactAmounts)
      if (row.foreign) {
        booking.currency = row.foreign.currency
        return request<ApiEntry>(path + '/foreign', { method: 'POST', body: { booking, eurPerUnit: row.foreign.eurPerUnit } })
      }
      return request<ApiEntry>(path, { method: 'POST', body: booking })
    },
    remove(id: string, reason?: string) {
      const path = `${portfolioPath()}/transactions/${encodeURIComponent(id)}`
      return reason ? request(path + '/void', { method: 'POST', body: { reason } }) : request(path, { method: 'DELETE' })
    },
    setWatched(id: string, value: boolean) {
      return request(`${portfolioPath()}/watchlist/${encodeURIComponent(id)}`, { method: value ? 'PUT' : 'DELETE' })
    },
  }
}
