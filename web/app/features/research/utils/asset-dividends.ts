import { cashMovement, compareTransactions } from '../../../shared/domain/portfolio-data.ts'
import type { Transaction } from '../../../shared/domain/portfolio-data'

export type DividendGrouping = 'month' | 'year'

function monthIndex(date: string) {
  return Number(date.slice(0, 4)) * 12 + Number(date.slice(5, 7)) - 1
}

function periodIndex(date: string, grouping: DividendGrouping) {
  return grouping === 'month' ? monthIndex(date) : Number(date.slice(0, 4))
}

function periodKey(index: number, grouping: DividendGrouping) {
  if (grouping === 'year') return String(index)
  const year = Math.floor(index / 12)
  const month = String((index % 12) + 1).padStart(2, '0')
  return `${year}-${month}`
}

export function calculateAssetDividends(
  assetId: string,
  transactions: readonly Transaction[],
  grouping: DividendGrouping,
  dividendQuantities: Readonly<Record<string, string>> = {},
) {
  const observed = transactions.filter((row) => row.assetId === assetId).sort(compareTransactions)
  // The Trade Republic importer gives the tax leg the same reference plus ":tax".
  const taxes = new Map<string, Transaction>()
  for (const row of observed) {
    if ((row.type === 'tax' || row.type === 'taxRefund') && row.reference?.startsWith('tr:')) {
      taxes.set(row.reference, row)
    }
  }

  const payments = observed
    .filter((row) => row.type === 'dividend')
    .map((payment) => {
      const units = dividendQuantities[payment.id]
      const bookedQuantity = units == null ? null : Number(units)
      const taxRow = payment.reference ? taxes.get(payment.reference + ':tax') : undefined
      const tax = taxRow?.date === payment.date ? cashMovement(taxRow) : null
      return {
        ...payment,
        bookedQuantity,
        grossPerShare: bookedQuantity !== null && bookedQuantity > 0 ? payment.amount / bookedQuantity : null,
        tax,
        net: cashMovement(payment) + (tax ?? 0),
      }
    })
  const first = observed[0]
  const last = observed.at(-1)

  if (!first || !last || !payments.length) return { payments, periods: [], total: 0 }

  const amounts = new Map<number, number>()
  for (const payment of payments) {
    const index = periodIndex(payment.date, grouping)
    amounts.set(index, (amounts.get(index) ?? 0) + payment.amount)
  }

  let total = 0
  const periods = []
  const end = periodIndex(last.date, grouping)
  for (let index = periodIndex(first.date, grouping); index <= end; index++) {
    const amount = amounts.get(index) ?? 0
    total += amount
    periods.push({ key: periodKey(index, grouping), amount, cumulative: total })
  }

  return { payments: payments.reverse(), periods, total }
}
