import type { SplitAdjustment } from '../../../shared/api/generated/stockify'
import { compareTransactions, type Transaction } from '../../../shared/domain/portfolio-data.ts'
import type { MarketQuotes } from '../api/research-backend'

// Only the current portfolio may use a broker split that isn't in the shared
// catalog yet. Core supplies the effective opening and closing quantities.
export function withBrokerSplits(quotes: MarketQuotes | null, splits: readonly SplitAdjustment[] = []) {
  const broker = splits.filter((split) => !split.inCatalog)
  if (!quotes || !broker.length) return quotes
  return {
    ...quotes,
    points: quotes.points.map((point) => {
      let factor = 1
      for (const split of broker) {
        if (split.date > point.date) factor *= Number(split.beforeUnits) / Number(split.afterUnits)
      }
      if (factor === 1) return point
      return {
        ...point,
        splitFactor: (point.splitFactor ?? 1) * factor,
        open: point.open * factor,
        high: point.high * factor,
        low: point.low * factor,
        close: point.close * factor,
      }
    }),
  }
}

// Convert quantities only for the two historical charts. Keep the actual
// transaction list intact, including timestamps and the original broker prices.
export function tradesInCurrentUnits(rows: Transaction[], splits: readonly SplitAdjustment[] = []) {
  if (!splits.length) return rows
  const byId = new Map(rows.map((row) => [row.id, row]))
  const applied = new Set(splits.map((split) => split.transactionId))
  return rows
    .filter((row) => row.type !== 'split' || !applied.has(row.id))
    .map((row) => {
      if (!row.quantity || (row.type !== 'buy' && row.type !== 'sell')) return row
      let factor = 1
      for (const split of splits) {
        const booking = split.transactionId && byId.get(split.transactionId)
        const before = !split.inCatalog && booking ? compareTransactions(row, booking) < 0 : row.date < split.date
        if (before) factor *= Number(split.afterUnits) / Number(split.beforeUnits)
      }
      // Price markers are converted separately using the factor of the quoted day.
      return factor === 1
        ? row
        : { ...row, quantity: row.quantity * factor, price: row.price ?? row.amount / row.quantity }
    })
}
