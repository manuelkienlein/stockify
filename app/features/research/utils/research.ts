import { numberFormat, percent, shortDate } from '../../../shared/utils/format'

export const periods = [
  { value: '1M', label: '1 M' },
  { value: '3M', label: '3 M' },
  { value: '6M', label: '6 M' },
  { value: 'YTD', label: 'Lfd. Jahr' },
  { value: '1Y', label: '1 J' },
  { value: 'ALL', label: 'Max.' },
] as const

export type Period = (typeof periods)[number]['value']

export const researchColors = {
  portfolio: '#6548ec',
  benchmark: '#8097bd',
  real: '#149982',
  inflation: '#d58a45',
  loss: '#dc687a',
  grid: '#eceef5',
  label: '#667289',
}

export function periodStartDate(end: string, period: Period | '3Y') {
  if (period === 'ALL') return undefined
  const start = new Date(`${end}T00:00:00Z`)
  if (period === 'YTD') {
    start.setUTCMonth(0, 1)
  } else {
    const months = { '1M': 1, '3M': 3, '6M': 6, '1Y': 12, '3Y': 36 }[period]
    const day = start.getUTCDate()
    start.setUTCMonth(start.getUTCMonth() - months, 1)
    const monthEnd = new Date(Date.UTC(start.getUTCFullYear(), start.getUTCMonth() + 1, 0))
    start.setUTCDate(Math.min(day, monthEnd.getUTCDate()))
  }

  return start.toISOString().slice(0, 10)
}

export function selectPeriod<T extends { date: string }>(points: T[], period: Period): T[] {
  const end = points.at(-1)?.date
  const start = end && periodStartDate(end, period)
  return start ? points.filter((point) => point.date >= start) : points
}

export function relativeReturn(value: number, baseline: number) {
  return baseline > -100 ? ((100 + value) / (100 + baseline) - 1) * 100 : 0
}

export function formatPercentagePoints(value: number) {
  return `${value > 0 ? '+' : ''}${numberFormat(value, 2)} Pp.`
}

export function chartDate(value: string) {
  return shortDate(value)
}

export function chartPercent(value: unknown) {
  return typeof value === 'number' && Number.isFinite(value) ? percent(value, 1, true) : '–'
}

export const monthLabel = new Intl.DateTimeFormat('de-DE', {
  month: 'short',
  year: '2-digit',
  timeZone: 'UTC',
})
