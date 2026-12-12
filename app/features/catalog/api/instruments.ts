import type {
  Instrument as ApiInstrument,
  InstrumentInput,
  InstrumentKind,
  PageInstrument,
  PriceBatchResult,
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
    change: 0,
    priceSource: 'trade',
    color: '#6347eb',
    initials: item.name.slice(0, 2).toUpperCase(),
    description: item.description ?? '',
  }
}

export function toInstrument(asset: Asset): Partial<InstrumentInput> {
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
        request<PageInstrument>('/api/v1/instruments', { query: { offset, limit: 500 } }),
      )
      return rows.map(fromInstrument)
    },
    async lookup(ids: string[]) {
      const instruments: Asset[] = []
      const unique = [...new Set(ids)]
      for (let offset = 0; offset < unique.length; offset += 500) {
        const items = await request<ApiInstrument[]>('/api/v1/instruments/lookup', {
          method: 'POST',
          body: unique.slice(offset, offset + 500),
        })
        instruments.push(...items.map(fromInstrument))
      }
      return instruments
    },
    async searchCatalog(q: string, signal: AbortSignal) {
      const page = await request<PageInstrument>('/api/v1/instruments', { query: { q, limit: 7 }, signal })
      return page.items.map(fromInstrument)
    },
    saveManualPrice(
      instrumentId: string,
      currency: string,
      price: { date: string; close: string; recordedAt?: string },
    ) {
      return request<PriceBatchResult>(`/api/v1/instruments/${encodeURIComponent(instrumentId)}/prices`, {
        method: 'POST',
        body: { source: 'MANUAL', currency, prices: [price] },
      })
    },
  }
}
