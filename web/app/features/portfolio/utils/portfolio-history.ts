const dayMs = 86_400_000
const earliestDate = '1900-01-01'

interface HistoryRange {
  from: string
  to: string
}

export function historyRange(
  asOf: string,
  months: number,
  firstBookingDate: string,
  year?: number,
): HistoryRange | undefined {
  if (year !== undefined) {
    const opening = `${year - 1}-12-31`
    const closing = `${year}-12-31`
    const from = opening < earliestDate ? earliestDate : opening
    const to = asOf < closing ? asOf : closing
    return from <= to ? { from, to } : undefined
  }

  const end = new Date(`${asOf}T00:00:00Z`)
  const startDate = new Date(Date.UTC(end.getUTCFullYear(), end.getUTCMonth() - months, 1))
  const lastDay = new Date(Date.UTC(startDate.getUTCFullYear(), startDate.getUTCMonth() + 1, 0)).getUTCDate()
  startDate.setUTCDate(Math.min(end.getUTCDate(), lastDay))
  const start = startDate.toISOString().slice(0, 10)
  const priorToInception = new Date(Date.parse(firstBookingDate) - dayMs).toISOString().slice(0, 10)
  const from = [earliestDate, start, priorToInception].sort().at(-1)!
  return { from, to: asOf }
}
