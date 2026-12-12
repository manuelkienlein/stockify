import type { PricePoint } from '../../../shared/domain/portfolio-data'

type DailyClose = Pick<PricePoint, 'date' | 'close'>

function closesByDate(points: readonly DailyClose[]) {
  const closes = new Map<string, number>()
  for (const { date, close } of points) {
    if (Number.isFinite(close) && close > 0) closes.set(date, close)
  }
  return closes
}

export function comparePricePerformance(primary: readonly DailyClose[], comparison: readonly DailyClose[]) {
  const primaryCloses = closesByDate(primary)
  const comparisonCloses = closesByDate(comparison)
  const sharedCloses = [...primaryCloses]
    .flatMap(([date, primaryClose]) => {
      const comparisonClose = comparisonCloses.get(date)
      return comparisonClose === undefined ? [] : [{ date, primaryClose, comparisonClose }]
    })
    .sort((left, right) => left.date.localeCompare(right.date))
  const start = sharedCloses[0]
  if (!start) return []

  return sharedCloses.map(({ date, primaryClose, comparisonClose }) => ({
    date,
    primaryReturnPct: ((primaryClose - start.primaryClose) / start.primaryClose) * 100,
    comparisonReturnPct: ((comparisonClose - start.comparisonClose) / start.comparisonClose) * 100,
  }))
}
