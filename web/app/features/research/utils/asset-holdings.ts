import { quantityAfterTransaction } from '../../portfolio/utils/investment-performance.ts'
import { compareTransactions } from '../../../shared/domain/portfolio-data.ts'
import type { Transaction } from '../../../shared/domain/portfolio-data'

export interface QuantityPoint {
  date: string
  quantity: number
  change: number
}

export function buildQuantityTimeline(
  transactions: readonly Transaction[],
  endDate: string,
  startDate?: string,
): QuantityPoint[] {
  const changes = transactions
    .filter((row) => row.date <= endDate && (row.type === 'buy' || row.type === 'sell' || row.type === 'split'))
    .sort(compareTransactions)
  const first = changes[0]
  if (!first || (startDate && startDate > endDate)) return []

  const start = startDate && startDate > first.date ? startDate : first.date
  const byDate = new Map<string, QuantityPoint>()
  let quantity = 0
  let opening = 0
  let hasObservedChange = false

  for (const row of changes) {
    const previous = quantity
    quantity = quantityAfterTransaction(previous, row)
    hasObservedChange ||= quantity !== previous
    if (row.date < start) {
      opening = quantity
    } else if (quantity !== previous) {
      const saved = byDate.get(row.date)
      byDate.set(row.date, { date: row.date, quantity, change: (saved?.change ?? 0) + (quantity - previous) })
    }
  }

  if (!hasObservedChange) return []
  const points = [...byDate.values()]
  if (!byDate.has(start)) points.unshift({ date: start, quantity: opening, change: 0 })
  if (!byDate.has(endDate) && endDate !== start) points.push({ date: endDate, quantity, change: 0 })
  return points
}
