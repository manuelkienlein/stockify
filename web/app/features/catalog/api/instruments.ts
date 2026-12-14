import type {
  Instrument as ApiInstrument,
  InstrumentInput,
  InstrumentKind,
} from '../../../shared/api/generated/stockify'
import type { Asset } from '../../../shared/domain/portfolio-data'
import { createApiClient, readPages } from '../../../shared/api/http.ts'

const apiKinds = {
  Aktie: 'STOCK',
  ETF: 'ETF',
  'Anleihen-ETF': 'BOND_ETF',
  Fonds: 'FUND',
  ETC: 'ETC',
  Krypto: 'CRYPTO',
} as const satisfies Record<Asset['category'], InstrumentKind>
const instrumentKinds = new Map<string, Asset['category']>(
  Object.entries(apiKinds).map(([local, api]) => [api, local as Asset['category']]),
)

type InstrumentDetails = Pick<ApiInstrument, 'id' | 'name' | 'symbol' | 'currency'> &
  Partial<Omit<ApiInstrument, 'kind'>> & { kind: string }

export function fromInstrument(item: InstrumentDetails): Asset {
  return {
    id: item.id,
    name: item.name,
    isin: item.isin ?? '',
    symbol: item.symbol,
    category: instrumentKinds.get(item.kind) ?? 'Fonds',
    country: item.country ?? '–',
    sector: item.sector ?? '–',
    pe: item.peTtm == null ? undefined : Number(item.peTtm),
    priceCurrency: item.quoteCurrency ?? undefined,
    priceDate: item.quoteDate ?? undefined,
    currency: item.currency,
    price: Number(item.close ?? 0),
    dailyChangePct: item.dailyChangePct == null ? null : Number(item.dailyChangePct),
    color: '#6347eb',
    initials: item.name.slice(0, 2).toUpperCase(),
    description: item.description ?? '',
  }
}

export function toInstrument(asset: Asset): InstrumentInput {
  return {
    id: asset.id,
    isin: asset.isin || undefined,
    symbol: asset.symbol,
    name: asset.name,
    kind: apiKinds[asset.category],
    currency: asset.currency,
    sector: asset.sector === '–' ? undefined : asset.sector,
    country: asset.country === '–' ? undefined : asset.country,
  }
}

export function instrumentApi(baseURL: string) {
  const request = createApiClient(baseURL)
  return {
    async catalog() {
      const rows = await readPages<ApiInstrument>((offset) =>
        request('listInstruments', { query: { offset, limit: 500 } }),
      )
      return rows.map(fromInstrument)
    },
    async lookup(ids: string[]) {
      const instruments: Asset[] = []
      const unique = [...new Set(ids)]
      for (let offset = 0; offset < unique.length; offset += 500) {
        const items = await request('lookupInstruments', {
          body: unique.slice(offset, offset + 500),
        })
        instruments.push(...items.map(fromInstrument))
      }
      return instruments
    },
    async searchCatalog(q: string, signal: AbortSignal) {
      const page = await request('listInstruments', { query: { q, limit: 7 }, signal })
      return page.items.map(fromInstrument)
    },
    saveManualPrice(
      instrumentId: string,
      currency: string,
      price: { date: string; close: string; recordedAt?: string },
    ) {
      return request('upsertPrices', { path: { instrumentId }, body: { source: 'MANUAL', currency, prices: [price] } })
    },
  }
}
