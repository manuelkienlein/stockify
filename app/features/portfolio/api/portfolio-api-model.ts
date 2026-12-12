import { fromInstrument } from '../../catalog/api/instruments.ts'
import type { Asset, Position } from '../../../shared/domain/portfolio-data'
import type { AssetPerformance, Lot, RealizedTrade } from '../utils/investment-performance'

import type { Summary as ApiSummary } from '../../../shared/api/generated/stockify'
export type {
  Summary as ApiSummary,
  AnnualReport as ApiAnnualReport,
  AnnualComparison as ApiAnnualComparison,
  History as ApiPortfolioHistory,
  Warning as PortfolioWarning,
} from '../../../shared/api/generated/stockify'

type NullableDecimal = string | number | null

export function decimalNumber(value: NullableDecimal) {
  return value == null ? null : Number(value)
}

export function readPortfolioSummary(summary: ApiSummary, catalogue: Asset[]) {
  const marks = new Map(summary.positions.map((position) => [position.instrumentId, position]))
  // A concurrent catalogue edit must not silently drop a valued position.
  const available = new Map(catalogue.map((asset) => [asset.id, asset]))
  for (const position of summary.positions) {
    if (!available.has(position.instrumentId)) {
      available.set(
        position.instrumentId,
        fromInstrument({
          id: position.instrumentId,
          symbol: position.symbol,
          name: position.name,
          kind: position.kind,
          currency: position.valuation?.fx?.currency ?? summary.currency,
        }),
      )
    }
  }
  const assets = [...available.values()].map((asset) => {
    const mark = marks.get(asset.id)?.valuation
    return mark
      ? {
          ...asset,
          price: Number(mark.price),
          priceCurrency: summary.currency,
          priceDate: mark.date,
          valuationKind: mark.kind,
          valuationSource: mark.source,
          valuationFx: mark.fx ?? undefined,
        }
      : asset
  })
  const byId = new Map(assets.map((asset) => [asset.id, asset]))
  const totalValue = decimalNumber(summary.totalValue)
  const positions = summary.positions
    .map((position): Position => {
      const asset = byId.get(position.instrumentId)!
      const quantity = Number(position.quantity)
      const cost = decimalNumber(position.costBasis)
      const value = decimalNumber(position.marketValue)
      const profit = decimalNumber(position.unrealizedProfit)
      return {
        asset,
        quantity,
        cost,
        value,
        profit,
        averageCost: cost !== null && quantity > 0 ? cost / quantity : null,
        returnPct: cost && profit !== null ? (profit / cost) * 100 : null,
        weight: totalValue && totalValue > 0 && value !== null ? (value / totalValue) * 100 : null,
        basisComplete: position.basisComplete,
      }
    })
    .sort((a, b) => {
      if (a.value === null) return b.value === null ? 0 : 1
      return b.value === null ? -1 : b.value - a.value
    })
  const realizations = new Map<string, RealizedTrade[]>()
  for (const trade of summary.realizedTrades) {
    const existing = realizations.get(trade.instrumentId) ?? []
    existing.push({
      transactionId: trade.transactionId,
      date: trade.date,
      kind: 'sell',
      quantity: Number(trade.quantity),
      proceeds: Number(trade.proceeds),
      cost: Number(trade.cost),
      profit: Number(trade.profit),
    })
    realizations.set(trade.instrumentId, existing)
  }
  const performance = new Map(
    summary.assetResults.map((item): [string, AssetPerformance] => {
      const position = marks.get(item.instrumentId)
      const profit = decimalNumber(item.totalProfit)
      const buyCosts = Number(item.buyCosts)
      const openLots = item.openLots.map(
        (lot): Lot => ({
          date: lot.date,
          quantity: Number(lot.quantity),
          unitCost: Number(lot.unitCost),
          unrealizedProfit: lot.unrealizedProfit === undefined ? undefined : decimalNumber(lot.unrealizedProfit),
          returnPct: lot.returnPct === undefined ? undefined : decimalNumber(lot.returnPct),
        }),
      )
      return [
        item.instrumentId,
        {
          assetId: item.instrumentId,
          quantity: Number(item.quantity),
          openCost: position ? decimalNumber(position.costBasis) : 0,
          marketValue: position ? decimalNumber(position.marketValue) : 0,
          realized: Number(item.realizedProfit),
          unrealized: decimalNumber(item.unrealizedProfit),
          dividends: Number(item.dividends),
          interest: Number(item.interest),
          taxes: Number(item.taxPaid) - Number(item.taxRefunded),
          fees: Number(item.fees),
          tradeFees: Number(item.tradeFees),
          total: profit,
          returnPct: profit !== null && buyCosts > 0 ? (profit / buyCosts) * 100 : null,
          buyCosts,
          soldProceeds: Number(item.soldProceeds),
          realizations: realizations.get(item.instrumentId) ?? [],
          openLots,
          unmatchedSplits: [],
          basisComplete: item.basisComplete,
        },
      ]
    }),
  )
  const invested = Number(summary.netContributions)
  return {
    assets,
    positions,
    performance,
    totalValue,
    invested,
    cash: Number(summary.cash),
    marketValue: decimalNumber(summary.marketValue),
    unrealized: decimalNumber(summary.unrealizedProfit),
    dividends: Number(summary.dividends),
    fees: Number(summary.fees),
    totalProfit: totalValue === null ? null : totalValue - invested,
  }
}
