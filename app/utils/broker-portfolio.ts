import { compareTransactions } from './portfolio-data'
import type { Asset, Transaction } from './portfolio-data'
import { splitRatio } from './investment-performance'

interface Mark {
  quantity: number
  price: number
  date?: string
}

export function markBrokerAssets(catalog: readonly Asset[], transactions: readonly Transaction[]): Asset[] {
  const marks = new Map<string, Mark>()
  for (const row of [...transactions].sort(compareTransactions)) {
    if (!row.assetId || !row.quantity) continue
    const mark = marks.get(row.assetId) ?? { quantity: 0, price: 0 }
    if ((row.type === 'buy' || row.type === 'sell') && row.quantity > 0) {
      mark.quantity = Math.max(0, mark.quantity + row.quantity * (row.type === 'buy' ? 1 : -1))
      const price = row.price ?? row.amount / row.quantity
      if (price > 0) {
        mark.price = price
        mark.date = row.date
      }
    } else if (row.type === 'split') {
      const ratio = splitRatio(mark.quantity, row.quantity)
      if (ratio) {
        mark.quantity += row.quantity
        mark.price /= ratio
      }
    }
    marks.set(row.assetId, mark)
  }

  return catalog.map((asset) => {
    const mark = marks.get(asset.id)
    return { ...asset, price: mark?.price ?? 0, priceDate: mark?.date, priceSource: 'trade' }
  })
}
