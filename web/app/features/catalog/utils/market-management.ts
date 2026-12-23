import type { ProviderRequest, RemoteListing, RemoteQuote } from '../../../shared/api/generated/stockify'

// The jobs endpoint interprets an omitted symbol as a request for the entire service.
// Only offer enabled EODHD symbols from the selected instrument, including manual schedules.
export function priceTargets(listings: RemoteListing[]) {
  return listings.flatMap((listing) =>
    listing.feeds.flatMap((feed) => {
      const symbol = feed.providerSymbol?.trim()
      if (feed.provider !== 'EODHD' || !symbol || !feed.interval || feed.interval === 'DISABLED') return []
      return [{ symbol, exchange: listing.exchange, currency: listing.currency }]
    }),
  )
}

export function priceRequest(targets: ReturnType<typeof priceTargets>, symbol: string): ProviderRequest | undefined {
  if (!symbol || !targets.some((target) => target.symbol === symbol)) return
  return { dataset: 'prices', provider: 'eodhd', symbol }
}

export function quoteText(quote: RemoteQuote) {
  // Retain the decimal string for small crypto prices and large values.
  const [whole, fraction = ''] = quote.close.split('.')
  return whole!.replace(/\B(?=(\d{3})+(?!\d))/g, '.') + ',' + fraction.padEnd(2, '0') + ' ' + quote.currency
}

const countries = new Intl.DisplayNames(['de'], { type: 'region', fallback: 'none' })

export function companyCountry(code?: string) {
  const country = code?.trim().toUpperCase()
  if (!country) return
  return /^[A-Z]{2}$/.test(country) ? (countries.of(country) ?? country) : country
}
