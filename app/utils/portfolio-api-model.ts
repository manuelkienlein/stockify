import type { Asset, Position } from './portfolio-data'
import type { AssetPerformance, Lot, RealizedTrade } from './investment-performance'

type Decimal = string | number
type NullableDecimal = Decimal | null

export interface PortfolioWarning {
  code: string
  transactionId: string | null
  instrumentId: string | null
  date: string
  quantity: NullableDecimal
}

interface ApiValuation {
  price: Decimal
  date: string
  kind: 'MARKET' | 'TRADE'
  source: string
  splitAdjusted: boolean
  fx?: Asset['valuationFx'] | null
}

interface ApiPosition {
  instrumentId: string
  quantity: Decimal
  costBasis: NullableDecimal
  marketValue: NullableDecimal
  realizedProfit: Decimal
  unrealizedProfit: NullableDecimal
  basisComplete: boolean
  valuation: ApiValuation | null
}

interface ApiRealizedTrade {
  transactionId: string
  instrumentId: string
  date: string
  quantity: Decimal
  proceeds: Decimal
  cost: Decimal
  profit: Decimal
}

interface ApiAssetResult {
  instrumentId: string
  quantity: Decimal
  realizedProfit: Decimal
  unrealizedProfit: NullableDecimal
  dividends: Decimal
  interest: Decimal
  taxPaid: Decimal
  taxRefunded: Decimal
  fees: Decimal
  tradeFees: Decimal
  buyCosts: Decimal
  soldProceeds: Decimal
  totalProfit: NullableDecimal
  basisComplete: boolean
  openLots: {
    date: string
    quantity: Decimal
    unitCost: Decimal
    unrealizedProfit?: NullableDecimal
    returnPct?: NullableDecimal
  }[]
}

export interface ApiSummary {
  currency: string
  asOf: string
  cash: Decimal
  marketValue: NullableDecimal
  totalValue: NullableDecimal
  netContributions: Decimal
  realizedProfit: Decimal
  unrealizedProfit: NullableDecimal
  dividends: Decimal
  interest: Decimal
  taxPaid: Decimal
  taxRefunded: Decimal
  fees: Decimal
  valuationComplete: boolean
  realizedProfitComplete: boolean
  positions: ApiPosition[]
  assetResults: ApiAssetResult[]
  realizedTrades: ApiRealizedTrade[]
  warnings: PortfolioWarning[]
}

interface ApiReportTotals {
  deposits: Decimal
  withdrawals: Decimal
  netContributions: Decimal
  netCashChange: Decimal
  realizedProfit: Decimal
  dividends: Decimal
  interest: Decimal
  taxPaid: Decimal
  taxRefunded: Decimal
  fees: Decimal
  tradeCount: number
  transactionCount: number
}

export interface ApiAnnualReport {
  year: number
  through: string
  completeYear: boolean
  openingCash: Decimal
  closingCash: Decimal
  totals: ApiReportTotals
  realizedProfitComplete: boolean
  months: { month: number; totals: ApiReportTotals }[]
  realizedTrades: ApiRealizedTrade[]
  warnings: PortfolioWarning[]
}

export interface ApiAnnualComparison {
  year: number
  through: string
  completeYear: boolean
  closingValue: NullableDecimal
  change: NullableDecimal
  changePct: NullableDecimal
  returnPct: NullableDecimal
  netContributions: Decimal
  taxPaid: Decimal
  taxRefunded: Decimal
  deposits: Decimal
  withdrawals: Decimal
  priceProfit: NullableDecimal
}

export interface ApiPortfolioHistory {
  from: string
  to: string
  points: {
    date: string
    cash: Decimal
    marketValue: NullableDecimal
    value: NullableDecimal
    netContributions: Decimal
    dividends?: Decimal
    interest?: Decimal
    returnPct: NullableDecimal
    drawdownPct: NullableDecimal
    complete: boolean
  }[]
  statistics: {
    openingValue: NullableDecimal
    closingValue: NullableDecimal
    incompleteDays: number
    returnPct: NullableDecimal
    netFlows: Decimal
    maxDrawdown: NullableDecimal
    volatility: NullableDecimal
    volatilityMonths: number
    profit: NullableDecimal
  }
  warnings: PortfolioWarning[]
}

export function decimalNumber(value: NullableDecimal) {
  return value == null ? null : Number(value)
}

export function readPortfolioSummary(summary: ApiSummary, catalogue: Asset[]) {
  const marks = new Map(summary.positions.map(position => [position.instrumentId, position]))
  const assets = catalogue.map((asset) => {
    const mark = marks.get(asset.id)?.valuation
    return mark ? { ...asset, price: Number(mark.price), priceCurrency: summary.currency, priceDate: mark.date, valuationKind: mark.kind, valuationSource: mark.source, valuationFx: mark.fx ?? undefined }
      : asset
  })
  const byId = new Map(assets.map(asset => [asset.id, asset]))
  const totalValue = decimalNumber(summary.totalValue)
  const positions = summary.positions.flatMap((position): Position[] => {
    const asset = byId.get(position.instrumentId)
    if (!asset) return []
    const quantity = Number(position.quantity)
    const cost = decimalNumber(position.costBasis)
    const value = decimalNumber(position.marketValue)
    const profit = decimalNumber(position.unrealizedProfit)
    return [{
      asset, quantity, cost, value, profit, averageCost: cost !== null && quantity > 0 ? cost / quantity : null,
      returnPct: cost && profit !== null ? profit / cost * 100 : null,
      weight: totalValue && totalValue > 0 && value !== null ? value / totalValue * 100 : null,
      basisComplete: position.basisComplete,
    }]
  }).sort((a, b) => {
    if (a.value === null) return b.value === null ? 0 : 1
    return b.value === null ? -1 : b.value - a.value
  })
  const realizations = new Map<string, RealizedTrade[]>()
  for (const trade of summary.realizedTrades) {
    const existing = realizations.get(trade.instrumentId) ?? []
    existing.push({
      transactionId: trade.transactionId, date: trade.date, kind: 'sell', quantity: Number(trade.quantity),
      proceeds: Number(trade.proceeds), cost: Number(trade.cost), profit: Number(trade.profit),
    })
    realizations.set(trade.instrumentId, existing)
  }
  const performance = new Map(summary.assetResults.map((item): [string, AssetPerformance] => {
    const position = marks.get(item.instrumentId)
    const profit = decimalNumber(item.totalProfit)
    const buyCosts = Number(item.buyCosts)
    const openLots = item.openLots.map((lot): Lot => ({
      date: lot.date, quantity: Number(lot.quantity), unitCost: Number(lot.unitCost),
      unrealizedProfit: lot.unrealizedProfit === undefined ? undefined : decimalNumber(lot.unrealizedProfit),
      returnPct: lot.returnPct === undefined ? undefined : decimalNumber(lot.returnPct),
    }))
    return [item.instrumentId, {
      assetId: item.instrumentId, quantity: Number(item.quantity), openCost: position ? decimalNumber(position.costBasis) : 0,
      marketValue: position ? decimalNumber(position.marketValue) : 0,
      realized: Number(item.realizedProfit), unrealized: decimalNumber(item.unrealizedProfit),
      dividends: Number(item.dividends), interest: Number(item.interest), taxes: Number(item.taxPaid) - Number(item.taxRefunded),
      fees: Number(item.fees), tradeFees: Number(item.tradeFees),
      total: profit, returnPct: profit !== null && buyCosts > 0 ? profit / buyCosts * 100 : null,
      buyCosts, soldProceeds: Number(item.soldProceeds), realizations: realizations.get(item.instrumentId) ?? [],
      openLots, unmatchedSplits: [], basisComplete: item.basisComplete,
    }]
  }))
  const invested = Number(summary.netContributions)
  return {
    assets, positions, performance, totalValue, invested, cash: Number(summary.cash),
    marketValue: decimalNumber(summary.marketValue), unrealized: decimalNumber(summary.unrealizedProfit),
    dividends: Number(summary.dividends), fees: Number(summary.fees),
    totalProfit: totalValue === null ? null : totalValue - invested,
  }
}
