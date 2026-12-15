import { cashMovement, type Transaction, type Asset } from '../../../shared/domain/portfolio-data.ts'
import type { ApiSummary, PortfolioWarning } from '../api/portfolio-api-model'
import { longDate, money, numberFormat } from '../../../shared/utils/format.ts'

type Movement = Pick<Transaction, 'type' | 'amount' | 'fee' | 'quantity'>
const pieces = new Intl.NumberFormat('de-DE', { maximumFractionDigits: 10, signDisplay: 'exceptZero' })

export function bookingAmount(row: Movement, currency = 'EUR') {
  if (row.type === 'split') return row.quantity == null ? 'Kein Geldfluss' : `${pieces.format(row.quantity)} Stück`
  const net = cashMovement(row)
  return (net > 0 ? '+' : '') + money(net, undefined, currency)
}

export function isStaleFxWarning(warning: PortfolioWarning) {
  return warning.code === 'STALE_FX_RATE'
}

export function isStaleMarketWarning(warning: PortfolioWarning) {
  return warning.code === 'STALE_MARKET_PRICE'
}

export function staleMarketPrices(summary: ApiSummary) {
  const affected = new Set(summary.warnings.filter(isStaleMarketWarning).map((warning) => warning.instrumentId))
  return summary.positions.flatMap(({ instrumentId, name, valuation }) =>
    valuation && affected.has(instrumentId)
      ? [`${name} · ${valuation.kind === 'TRADE' ? 'Buchung' : 'Kurs'} vom ${longDate(valuation.date)}`]
      : [],
  )
}

export function staleFxRates(summary: ApiSummary) {
  const affected = new Set(summary.warnings.filter(isStaleFxWarning).map((warning) => warning.instrumentId))
  const rates = new Set<string>()
  for (const { instrumentId, valuation } of summary.positions) {
    const fx = valuation?.fx
    if (fx && affected.has(instrumentId)) rates.add(`${fx.currency} vom ${longDate(fx.rateDate)}`)
  }
  return [...rates].sort()
}

export function valuationDisplay(asset: Asset, baseCurrency = 'EUR') {
  const date = asset.priceDate ? longDate(asset.priceDate) : ''
  const digits = asset.price > 0 && asset.price < 0.01 ? 8 : 2
  if (!asset.valuationKind || asset.priceCurrency !== baseCurrency) {
    const original =
      asset.price > 0 && asset.priceCurrency
        ? `Katalog · ${numberFormat(asset.price, digits)} ${asset.priceCurrency}`
        : ''
    return { value: 'Bewertung fehlt', detail: original ? [original, date].filter(Boolean).join(' · ') : '' }
  }
  const source = asset.valuationKind === 'TRADE' ? 'Buchung' : asset.valuationSource || 'Marktkurs'
  return { value: money(asset.price, digits, baseCurrency), detail: [source, date].filter(Boolean).join(' · ') }
}
