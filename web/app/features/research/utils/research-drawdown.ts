import type { PricePoint } from '../../../shared/domain/portfolio-data.ts'

export function drawdownInRange(quotes: readonly Pick<PricePoint, 'date' | 'close'>[], from: string, to: string) {
  const points: { date: string; drawdownPct: number }[] = []
  let peak = 0
  let maximum = 0

  for (const { date, close } of quotes) {
    if (date < from || date > to) continue
    peak = Math.max(peak, close)
    const drawdownPct = peak > 0 ? ((close - peak) / peak) * 100 : 0
    points.push({ date, drawdownPct })
    maximum = Math.min(maximum, drawdownPct)
  }

  return { points, maximum: points.length > 1 ? maximum : null }
}
