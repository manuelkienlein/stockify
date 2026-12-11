import { assetPriceOn, benchmarkFactor, compareTransactions, dateFromOffset, dateOffset, demoAssets, demoDate, demoDays, demoStart, summarizeTransactionIncome } from './portfolio-data.ts'
import type { Asset, HistoryPoint, Position, Transaction } from './portfolio-data'
import { calculateInvestmentPerformance, quantityAfterTransaction } from './investment-performance.ts'
import type { AssetPerformance } from './investment-performance'

interface Ledger { cash: number; invested: number; holdings: Map<string, number> }

function makeLedger(): Ledger {
  return { cash: 0, invested: 0, holdings: new Map() }
}

function applyQuantity(ledger: Ledger, transaction: Transaction) {
  const { assetId } = transaction
  if (!assetId) return

  const newQuantity = quantityAfterTransaction(ledger.holdings.get(assetId) ?? 0, transaction)
  if (!newQuantity) ledger.holdings.delete(assetId)
  else ledger.holdings.set(assetId, newQuantity)
}

function applyTransaction(ledger: Ledger, transaction: Transaction) {
  const { type, amount, fee } = transaction
  if (type === 'split') {
    applyQuantity(ledger, transaction)
    return 0
  }
  ledger.cash -= fee
  if (type === 'buy' || type === 'sell') applyQuantity(ledger, transaction)

  switch (type) {
    case 'deposit':
      ledger.invested += amount
      ledger.cash += amount
      return amount
    case 'withdrawal':
      ledger.invested -= amount
      ledger.cash -= amount
      return -amount
    case 'sell':
    case 'dividend':
    case 'interest':
    case 'taxRefund':
      ledger.cash += amount
      break
    default:
      ledger.cash -= amount
  }
  return 0
}

function ordered(transactions: readonly Transaction[]) {
  return [...transactions].sort(compareTransactions)
}

export function calculatePortfolio(transactions: readonly Transaction[], performance?: ReadonlyMap<string, AssetPerformance>, assets: readonly Asset[] = demoAssets) {
  const ledger = makeLedger()
  for (const transaction of ordered(transactions)) applyTransaction(ledger, transaction)

  const evaluated = performance ?? calculateInvestmentPerformance(transactions, assets)
  const positions: Position[] = []
  for (const asset of assets) {
    const result = evaluated.get(asset.id)
    if (!result?.quantity) continue
    const { quantity, openCost: cost, marketValue: value, unrealized: profit } = result
    positions.push({ asset, quantity, cost, value, profit, basisComplete: result.basisComplete, averageCost: cost === null ? null : cost / quantity,
      returnPct: cost && profit !== null ? profit / Math.abs(cost) * 100 : null, weight: 0 })
  }

  const valuationComplete = [...evaluated.values()].every(item => item.basisComplete !== false && item.marketValue !== null)
  const marketValue = valuationComplete ? positions.reduce((sum, position) => sum + (position.value ?? 0), 0) : null
  const totalValue = marketValue === null ? null : marketValue + ledger.cash
  for (const position of positions) position.weight = totalValue !== null && totalValue > 0 && position.value !== null ? position.value / totalValue * 100 : null

  return {
    positions: positions.sort((a, b) => (b.value ?? 0) - (a.value ?? 0)),
    marketValue,
    totalValue,
    cash: ledger.cash,
    invested: ledger.invested,
    totalProfit: totalValue === null ? null : totalValue - ledger.invested,
    ...summarizeTransactionIncome(transactions),
  }
}

export function calculateHistory(transactions: readonly Transaction[]): HistoryPoint[] {
  const rows = ordered(transactions)
  const firstOffset = Math.min(0, dateOffset(rows[0]?.date ?? demoStart))
  const lastOffset = Math.max(demoDays, dateOffset(rows.at(-1)?.date ?? demoDate))
  const olderStride = Math.max(1, Math.ceil((lastOffset - firstOffset) / 1800))
  const ledger = makeLedger()
  const history: HistoryPoint[] = []
  let rowIndex = 0
  let previousValue = 0
  let previousBenchmarkFactor = benchmarkFactor(firstOffset)
  let benchmark = 0
  let returnIndex = 1
  let highWater = 1

  for (let offset = firstOffset; offset <= lastOffset; offset++) {
    const date = dateFromOffset(offset)
    let netFlow = 0
    while (rows[rowIndex]?.date === date) {
      netFlow += applyTransaction(ledger, rows[rowIndex]!)
      rowIndex++
    }

    let value = ledger.cash
    for (const [assetId, quantity] of ledger.holdings) value += quantity * assetPriceOn(assetId, offset)
    if (previousValue > 0) returnIndex *= (value - netFlow) / previousValue
    previousValue = value
    highWater = Math.max(highWater, returnIndex)

    const index = benchmarkFactor(offset)
    benchmark = benchmark * index / previousBenchmarkFactor + netFlow
    previousBenchmarkFactor = index

    if (offset > firstOffset && offset < lastOffset - 731 && (offset - firstOffset) % olderStride !== 0 && !netFlow) {
      // Older chart points are sampled, but reports still need each month-end valuation.
      const monthEnd = date.slice(8) >= '28' && dateFromOffset(offset + 1).slice(0, 7) !== date.slice(0, 7)
      if (!monthEnd) continue
    }

    history.push({
      date, value, invested: ledger.invested, benchmark,
      returnPct: (returnIndex - 1) * 100,
      benchmarkPct: (index - 1) * 100,
      drawdownPct: (returnIndex / highWater - 1) * 100,
      inflationPct: 4.7 * Math.max(0, Math.min(1, offset / demoDays)),
    })
  }

  return history
}
