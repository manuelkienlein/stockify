import type {
  ApiQueries,
  Entry as ApiEntry,
  EntryPage,
  ImportBatch,
  ImportResult,
  LedgerOverview,
  Upload,
} from '../../../shared/api/generated/stockify'
import { toInstrument } from '../../catalog/api/instruments.ts'
import { createApiClient, readPages } from '../../../shared/api/http.ts'

import { apiTypes, toEntry, withImportReferences } from '../../transactions/api/booking-mapper.ts'
import type { Transaction, TransactionDraft } from '../../../shared/domain/portfolio-data'
import type { CsvPreview } from '../../transactions/utils/transaction-csv'
import type {
  AnnualComparison as ApiAnnualComparison,
  AnnualReport as ApiAnnualReport,
  History as ApiPortfolioHistory,
  Summary as ApiSummary,
} from '../../../shared/api/generated/stockify'

const transactionTypes = new Map(Object.entries(apiTypes).map(([local, api]) => [api, local as Transaction['type']]))
export type EntryQuery = ApiQueries['GET /api/v1/portfolios/{portfolioId}/transactions']

export function ledgerFilters(term: string, kind: string, year: string): EntryQuery {
  const type = Object.hasOwn(apiTypes, kind) ? apiTypes[kind as keyof typeof apiTypes] : undefined
  return {
    ...(type ? { type } : {}),
    ...(term.trim() ? { q: term.trim() } : {}),
    ...(year !== 'all' ? { from: year + '-01-01', to: year + '-12-31' } : {}),
  }
}

function fromEntry(entry: ApiEntry): Transaction {
  const type = transactionTypes.get(entry.type)
  if (!type) throw new Error(`Unbekannter Buchungstyp in der API: ${entry.type}`)
  return {
    id: entry.id,
    assetId: entry.instrumentId ?? undefined,
    type,
    date: entry.date,
    ledgerId: entry.id,
    corporateActionId: entry.corporateActionId ?? undefined,
    settlement: entry.settlement ?? undefined,
    timestamp: entry.timestamp?.replace(/\+00:00$/, 'Z'),
    quantity: entry.quantity == null ? undefined : Number(entry.quantity),
    price: entry.unitPrice == null ? undefined : Number(entry.unitPrice),
    amount: Number(entry.amount),
    fee: Number(entry.fee),
    exactAmounts: {
      amount: String(entry.amount),
      fee: String(entry.fee),
      quantity: entry.quantity == null ? undefined : String(entry.quantity),
      unitPrice: entry.unitPrice == null ? undefined : String(entry.unitPrice),
    },
    source: entry.source === 'MANUAL' ? 'Manuell' : 'CSV',
    reference: entry.externalReference ?? undefined,
    note: entry.note ?? undefined,
  }
}

export function stockifyApi(baseURL: string, activePortfolio?: () => string | undefined) {
  const request = createApiClient(baseURL)

  function portfolioPath() {
    const id = activePortfolio?.()
    if (!id) throw new Error('Das angemeldete Depot ist nicht verfügbar.')
    return `/api/v1/portfolios/${encodeURIComponent(id)}`
  }

  async function submitImport(preview: CsvPreview, filename: string, previewOnly = false, uploadId?: string) {
    const rows = await withImportReferences(preview)
    const native =
      preview.format === 'trade-republic' ||
      (rows.length > 0 && rows.every((row) => row.externalReference?.startsWith('tr:')))
    return request<ImportResult>(`${portfolioPath()}/imports${previewOnly ? '/preview' : ''}`, {
      method: 'POST',
      body: {
        filename,
        uploadId,
        source: native ? 'TRADE_REPUBLIC' : 'CSV',
        instruments: preview.assets.map(toInstrument),
        transactions: rows,
      },
    })
  }

  return {
    async transactionPage(query: EntryQuery, signal?: AbortSignal) {
      const page = await request<EntryPage>(portfolioPath() + '/transactions', { query, signal })
      return { total: page.total, items: page.items.map(fromEntry) }
    },
    async transactions(filters: EntryQuery = {}, signal?: AbortSignal) {
      const path = portfolioPath() + '/transactions'
      const entries = await readPages<ApiEntry>((offset) =>
        request<EntryPage>(path, { query: { ...filters, offset, limit: 200 }, signal }),
      )
      return entries.map(fromEntry)
    },
    overview() {
      return request<LedgerOverview>(portfolioPath() + '/transactions/overview')
    },
    watchlist() {
      return request<string[]>(portfolioPath() + '/watchlist')
    },
    async latestImport() {
      const imports = await request<ImportBatch[]>(portfolioPath() + '/imports')
      const latest = imports.find((batch) => batch.source === 'TRADE_REPUBLIC' && batch.added > 0)
      return latest ? { date: latest.receivedAt, filename: latest.filename, added: latest.added } : null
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
    archiveUpload(file: File) {
      return request<Upload>(portfolioPath() + '/imports/upload', {
        method: 'POST',
        query: { filename: file.name },
        headers: { 'Content-Type': 'application/octet-stream' },
        body: file,
      })
    },
    submitImport,
    async add(row: TransactionDraft) {
      const path = `${portfolioPath()}/transactions`
      const booking = toEntry(row, row.reference, row.exactAmounts)
      if (row.foreign) {
        booking.currency = row.foreign.currency
        return request<ApiEntry>(path + '/foreign', {
          method: 'POST',
          body: { booking, eurPerUnit: row.foreign.eurPerUnit },
        })
      }
      return request<ApiEntry>(path, { method: 'POST', body: booking })
    },
    remove(id: string, reason?: string) {
      const path = `${portfolioPath()}/transactions/${encodeURIComponent(id)}`
      return reason
        ? request(path + '/void', { method: 'POST', body: { reason } })
        : request(path, { method: 'DELETE' })
    },
    setWatched(id: string, value: boolean) {
      return request(`${portfolioPath()}/watchlist/${encodeURIComponent(id)}`, { method: value ? 'PUT' : 'DELETE' })
    },
  }
}
