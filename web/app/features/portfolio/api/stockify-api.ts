import type { ApiRequests, Entry as ApiEntry } from '../../../shared/api/generated/stockify'
import { toInstrument } from '../../catalog/api/instruments.ts'
import { createApiClient, readPages } from '../../../shared/api/http.ts'

import { apiTypes, toEntry, withImportReferences } from '../../transactions/api/booking-mapper.ts'
import type { Transaction, TransactionDraft } from '../../../shared/domain/portfolio-data'
import type { CsvPreview } from '../../transactions/utils/transaction-csv'

const transactionTypes = new Map(Object.entries(apiTypes).map(([local, api]) => [api, local as Transaction['type']]))
export type EntryQuery = NonNullable<ApiRequests['listTransactions']['query']>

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

export function stockifyApi(
  baseURL: string,
  activePortfolio?: () => string | undefined,
  activeCurrency: () => string = () => 'EUR',
) {
  const request = createApiClient(baseURL)

  function portfolioPath() {
    const id = activePortfolio?.()
    if (!id) throw new Error('Das angemeldete Depot ist nicht verfügbar.')
    return { portfolioId: id }
  }

  async function submitImport(preview: CsvPreview, filename: string, previewOnly = false, uploadId?: string) {
    const path = portfolioPath()
    const rows = await withImportReferences(preview, activeCurrency())
    const native =
      preview.format === 'trade-republic' ||
      (rows.length > 0 && rows.every((row) => row.externalReference?.startsWith('tr:')))
    return request(previewOnly ? 'previewImport' : 'createImport', {
      path,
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
      const page = await request('listTransactions', { path: portfolioPath(), query, signal })
      return { total: page.total, netAmount: page.netAmount, items: page.items.map(fromEntry) }
    },
    async transactions(filters: EntryQuery = {}, signal?: AbortSignal) {
      const path = portfolioPath()
      const entries = await readPages<ApiEntry>((offset) =>
        request('listTransactions', { path, query: { ...filters, offset, limit: 200 }, signal }),
      )
      return entries.map(fromEntry)
    },
    overview() {
      return request('getLedgerOverview', { path: portfolioPath() })
    },
    watchlist() {
      return request('getWatchlist', { path: portfolioPath() })
    },
    async latestImport() {
      const imports = await request('listImports', { path: portfolioPath() })
      const latest = imports.find((batch) => batch.source === 'TRADE_REPUBLIC' && batch.added > 0)
      return latest ? { date: latest.receivedAt, filename: latest.filename, added: latest.added } : null
    },
    summary() {
      return request('getPortfolioSummary', { path: portfolioPath() })
    },
    annualComparison(signal?: AbortSignal) {
      return request('listAnnualReports', { path: portfolioPath(), signal })
    },
    annualReport(year: number, signal?: AbortSignal) {
      return request('getAnnualReport', { path: { ...portfolioPath(), year: String(year) }, signal })
    },
    history(from: string, to: string, signal?: AbortSignal) {
      return request('getPortfolioHistory', { path: portfolioPath(), query: { from, to }, signal })
    },
    importStatus(id: string) {
      return request('getImport', { path: { ...portfolioPath(), id } })
    },
    archiveUpload(file: File) {
      return request('createUpload', { path: portfolioPath(), query: { filename: file.name }, body: file })
    },
    submitImport,
    async add(row: TransactionDraft) {
      const path = portfolioPath()
      const booking = toEntry(row, activeCurrency())
      if (row.foreign) {
        booking.currency = row.foreign.currency
        return request('createForeignTransaction', { path, body: { booking, exchangeRate: row.foreign.exchangeRate } })
      }
      return request('createTransaction', { path, body: booking })
    },
    remove(id: string, reason?: string) {
      const path = { ...portfolioPath(), transactionId: id }
      return request('cancelTransaction', { path, body: { reason } })
    },
    setWatched(id: string, value: boolean) {
      return request(value ? 'addWatchlistItem' : 'deleteWatchlistItem', {
        path: { ...portfolioPath(), instrumentId: id },
      })
    },
  }
}
