import { compareTransactions, demoAssets } from './portfolio-data.ts'
import type { Asset, PricePoint, Transaction } from './portfolio-data'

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

interface LedgerEntry {
  lots: Lot[]
  firstOpen: number
  realizations: RealizedTrade[]
  dividends: number
  interest: number
  taxes: number
  fees: number
  tradeFees: number
  buyCosts: number
  soldProceeds: number
  unmatchedSplits: string[]
  basisComplete: boolean
}

function newEntry(): LedgerEntry {
  return { lots: [], firstOpen: 0, realizations: [], dividends: 0, interest: 0, taxes: 0, fees: 0, tradeFees: 0, buyCosts: 0, soldProceeds: 0, unmatchedSplits: [], basisComplete: true }
}

export function splitRatio(heldQuantity: number, deltaQuantity: number) {
  const updatedQuantity = heldQuantity + deltaQuantity
  if (!Number.isFinite(updatedQuantity) || !heldQuantity || !updatedQuantity
    || Math.sign(heldQuantity) !== Math.sign(updatedQuantity)) return undefined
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

function applySplit(entry: LedgerEntry, trade: Transaction) {
  const lots = entry.lots.slice(entry.firstOpen)
  const quantity = lots.reduce((sum, lot) => sum + lot.quantity, 0)
  const ratio = splitRatio(quantity, trade.quantity ?? 0)
  if (!ratio) {
    entry.unmatchedSplits.push(trade.id)
    return
  }

  for (const lot of lots) {
    lot.quantity *= ratio
    lot.unitCost /= ratio
  }
}

function addTrade(entry: LedgerEntry, trade: Transaction, quantity: number, longOnly: boolean) {
  const isBuy = trade.type === 'buy'
  const direction = isBuy ? 1 : -1
  const cash = isBuy ? trade.amount + trade.fee : trade.amount - trade.fee
  const unitCost = cash / quantity
  entry.tradeFees += trade.fee
  if (isBuy) entry.buyCosts += cash
  else entry.soldProceeds += cash

  let remaining = quantity
  let proceeds = 0
  let cost = 0
  while (remaining > 0) {
    const lot = entry.lots[entry.firstOpen]
    if (!lot || Math.sign(lot.quantity) === direction) break

    const closed = Math.min(remaining, Math.abs(lot.quantity))
    proceeds += closed * (isBuy ? lot.unitCost : unitCost)
    cost += closed * (isBuy ? unitCost : lot.unitCost)
    lot.quantity += direction * closed
    remaining -= closed
    if (lot.quantity === 0) entry.firstOpen++
  }

  const closed = quantity - remaining
  if (closed > 0 && entry.basisComplete) {
    entry.realizations.push({
      transactionId: trade.id, date: trade.date, kind: isBuy ? 'cover' : 'sell',
      quantity: closed, proceeds, cost, profit: proceeds - cost,
    })
  }
  if (remaining > 0 && longOnly && !isBuy) {
    entry.basisComplete = false
  } else if (remaining > 0) {
    entry.lots.push({ date: trade.date, quantity: direction * remaining, unitCost })
  }
}

export function calculateInvestmentPerformance(transactions: readonly Transaction[], assets: readonly Asset[] = demoAssets, longOnly = false) {
  const byAsset = new Map(assets.map(asset => [asset.id, asset]))
  const entries = new Map<string, LedgerEntry>()
  const sorted = [...transactions].sort(compareTransactions)

  for (const trade of sorted) {
    if (!trade.assetId || !byAsset.has(trade.assetId)) continue
    const entry = entries.get(trade.assetId) ?? newEntry()
    entries.set(trade.assetId, entry)
    if (trade.type === 'split') {
      applySplit(entry, trade)
      if (longOnly && entry.unmatchedSplits.length) entry.basisComplete = false
    } else if ((trade.type === 'buy' || trade.type === 'sell') && trade.quantity && Number.isFinite(trade.quantity) && trade.quantity > 0) {
      addTrade(entry, trade, trade.quantity, longOnly)
    } else {
      entry.fees += trade.fee
      if (trade.type === 'dividend') entry.dividends += trade.amount
      if (trade.type === 'interest') entry.interest += trade.amount
      if (trade.type === 'tax') entry.taxes += trade.amount
      if (trade.type === 'taxRefund') entry.taxes -= trade.amount
      if (trade.type === 'fee') entry.fees += trade.amount
    }
  }

  const results = new Map<string, AssetPerformance>()
  for (const [assetId, entry] of entries) {
    const asset = byAsset.get(assetId)!
    const openLots = entry.lots.slice(entry.firstOpen)
    const quantity = openLots.reduce((sum, lot) => sum + lot.quantity, 0)
    const openCost = entry.basisComplete ? openLots.reduce((sum, lot) => sum + lot.quantity * lot.unitCost, 0) : null
    const marketValue = entry.basisComplete ? quantity * asset.price : null
    const realized = entry.realizations.reduce((sum, realization) => sum + realization.profit, 0)
    const unrealized = marketValue === null || openCost === null ? null : marketValue - openCost
    const total = unrealized === null ? null : realized + unrealized + entry.dividends + entry.interest - entry.taxes - entry.fees
    results.set(assetId, {
      assetId, quantity, openCost, marketValue, realized, unrealized, total, openLots: entry.basisComplete ? openLots : [],
      returnPct: total !== null && entry.buyCosts > 0 ? total / entry.buyCosts * 100 : null,
      buyCosts: entry.buyCosts, soldProceeds: entry.soldProceeds, tradeFees: entry.tradeFees,
      dividends: entry.dividends, interest: entry.interest, taxes: entry.taxes, fees: entry.fees,
      realizations: entry.realizations, unmatchedSplits: entry.unmatchedSplits, basisComplete: entry.basisComplete,
    })
  }

  return results
}

export function buildHoldingHistory(assetId: string, transactions: readonly Transaction[], quotes: readonly PricePoint[]): HoldingPoint[] {
  const trades = transactions.filter(trade => trade.assetId === assetId && (trade.type === 'buy' || trade.type === 'sell' || trade.type === 'split'))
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
