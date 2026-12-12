import { compareTransactions } from '../../../shared/domain/portfolio-data.ts'
import type { PricePoint, Transaction } from '../../../shared/domain/portfolio-data'

export interface Lot {
  date: string
  quantity: number
  unitCost: number
  unrealizedProfit?: number | null
  returnPct?: number | null
}

export interface RealizedTrade {
  transactionId: string
  date: string
  kind: 'sell' | 'cover'
  quantity: number
  proceeds: number
  cost: number
  profit: number
}

export interface AssetPerformance {
  assetId: string
  quantity: number
  openCost: number | null
  marketValue: number | null
  realized: number
  unrealized: number | null
  dividends: number
  interest: number
  taxes: number
  fees: number
  tradeFees: number
  total: number | null
  returnPct: number | null
  buyCosts: number
  soldProceeds: number
  realizations: RealizedTrade[]
  openLots: Lot[]
  unmatchedSplits: string[]
  basisComplete?: boolean
}

export interface HoldingPoint {
  date: string
  quantity: number
  close: number
  drawdownPct: number
}

export function splitRatio(heldQuantity: number, deltaQuantity: number) {
  const updatedQuantity = heldQuantity + deltaQuantity
  if (
    !Number.isFinite(updatedQuantity) ||
    !heldQuantity ||
    !updatedQuantity ||
    Math.sign(heldQuantity) !== Math.sign(updatedQuantity)
  )
    return undefined
  const ratio = updatedQuantity / heldQuantity
  return Number.isFinite(ratio) ? ratio : undefined
}

export function quantityAfterTransaction(quantity: number, transaction: Pick<Transaction, 'type' | 'quantity'>) {
  const delta = transaction.quantity ?? 0
  if (!Number.isFinite(delta)) return quantity
  let updated = quantity
  switch (transaction.type) {
    case 'buy':
      if (delta > 0) updated = quantity + delta
      break
    case 'sell':
      if (delta > 0) updated = quantity - delta
      break
    case 'split':
      if (splitRatio(quantity, delta)) updated = quantity + delta
  }
  return updated
}

export function buildHoldingHistory(
  assetId: string,
  transactions: readonly Transaction[],
  quotes: readonly PricePoint[],
): HoldingPoint[] {
  const trades = transactions
    .filter(
      (trade) => trade.assetId === assetId && (trade.type === 'buy' || trade.type === 'sell' || trade.type === 'split'),
    )
    .sort(compareTransactions)
  let tradeIndex = 0
  let quantity = 0
  let peak = 0

  return quotes.map(({ date, close }) => {
    let trade = trades[tradeIndex]
    while (trade && trade.date <= date) {
      quantity = quantityAfterTransaction(quantity, trade)
      trade = trades[++tradeIndex]
    }
    peak = Math.max(peak, close)
    return { date, quantity, close, drawdownPct: peak > 0 ? (close / peak - 1) * 100 : 0 }
  })
}
