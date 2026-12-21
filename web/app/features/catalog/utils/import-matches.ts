import type { ImportMatch } from '../../../shared/api/generated/stockify'
import type { Asset } from '../../../shared/domain/portfolio-data'

type Instrument = Pick<Asset, 'id' | 'name' | 'symbol' | 'isin' | 'currency'>
export type MatchFilter = 'all' | 'open' | 'recognized' | 'confirmed'

export function importRows(matches: ImportMatch[], instruments: Instrument[]) {
  const byId = new Map(instruments.map((asset) => [asset.id, asset]))
  const options = instruments.map((asset) => ({
    value: asset.id,
    label: [asset.name, asset.symbol, asset.isin || asset.id, asset.currency].filter(Boolean).join(' · '),
    isin: asset.isin,
  }))
  const byIsin = new Map(options.filter((option) => option.isin).map((option) => [option.isin, option]))
  return matches.map((match) => {
    const { identifier: item, instrumentId, confirmed } = match
    const source = item.source === 'TRADE_REPUBLIC' ? 'Trade Republic' : item.source
    const target = instrumentId ? byId.get(instrumentId) : undefined
    const sameIsin = item.isin && byIsin.get(item.isin)
    const choices = instrumentId ? [] : !item.isin ? options : sameIsin ? [sameIsin] : []
    const status = confirmed ? 'confirmed' : instrumentId ? 'recognized' : 'open'
    return {
      key: JSON.stringify([item.source, item.brokerId, item.isin, item.name, instrumentId, confirmed]),
      match,
      item,
      source,
      target,
      choices,
      status,
      search: [source, item.name, item.isin, item.brokerId, instrumentId, target?.name, target?.symbol, target?.isin]
        .join(' ')
        .toLowerCase(),
    }
  })
}

export function visibleMatches(rows: ReturnType<typeof importRows>, filter: MatchFilter, search: string) {
  const term = search.trim().toLowerCase()
  const visible = rows.filter((row) => (filter === 'all' || row.status === filter) && row.search.includes(term))
  const automatic = visible.filter((row) => row.status === 'recognized' && row.target).map((row) => row.match)
  return { visible, automatic }
}
