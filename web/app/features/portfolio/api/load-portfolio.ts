import type { Asset, Transaction } from '../../../shared/domain/portfolio-data'
import type { LedgerOverview } from '../../../shared/api/generated/stockify'
import type { stockifyApi } from './stockify-api'

export interface PortfolioBook {
  overview: LedgerOverview
  assets: Asset[]
  recent: Transaction[]
  watchlist: string[]
}

type PortfolioReads = Pick<ReturnType<typeof stockifyApi>, 'summary' | 'overview' | 'transactionPage' | 'watchlist'>

export async function loadPortfolio(
  api: PortfolioReads,
  lookup: (ids: string[]) => Promise<Asset[]>,
  cached: PortfolioBook | null,
) {
  const [summary, overview, latest, watched] = await Promise.all([
    api.summary(),
    api.overview(),
    api.transactionPage({ limit: 4, newestFirst: true }),
    cached ? cached.watchlist : api.watchlist(),
  ])
  const required = new Set([...overview.instrumentIds, ...watched, ...summary.positions.map((row) => row.instrumentId)])
  const known = (cached?.assets ?? []).filter((asset) => required.has(asset.id))
  for (const asset of known) required.delete(asset.id)
  const loaded = required.size ? await lookup([...required]) : []
  const book: PortfolioBook = { overview, recent: latest.items, assets: [...known, ...loaded], watchlist: watched }
  return { summary, book }
}
