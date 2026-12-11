import { summarizeTransactionIncome } from './portfolio-data.ts'
import type { HistoryPoint, Transaction } from './portfolio-data'

export interface AnnualPoint {
  date: string
  value: number
  netFlows: number
  flowAdjustedValue: number
  returnPct: number | null
  benchmarkPct: number | null
  drawdownPct: number | null
}

export interface AnnualMonth {
  month: number
  date: string | null
  value: number | null
  returnPct: number | null
  benchmarkPct: number | null
  netFlows: number
  partial: boolean
}

export interface AnnualReport {
  year: number
  startDate: string
  endDate: string
  partialStart: boolean
  partialEnd: boolean
  openingValue: number
  closingValue: number
  deposits: number
  withdrawals: number
  netFlows: number
  profit: number
  valueChange: number
  returnPct: number | null
  benchmarkPct: number | null
  excessPct: number | null
  realReturnPct: number | null
  volatilityPct: number | null
  volatilityMonths: number
  maxDrawdownPct: number | null
  drawdownPeakDate: string | null
  drawdownLowDate: string | null
  positiveMonths: number
  negativeMonths: number
  dividends: number
  interest: number
  taxPaid: number
  taxRefunds: number
  taxes: number
  fees: number
  daysWithValuation: number
  turnover: number
  transactionsCount: number
  buysCount: number
  sellsCount: number
  series: AnnualPoint[]
  months: AnnualMonth[]
}

const monthOf = (date: string) => Number(date.slice(5, 7))

function monthEnd(year: number, month: number) {
  return new Date(Date.UTC(year, month, 0)).toISOString().slice(0, 10)
}

function rebasePct(current: number, base: number) {
  if (!Number.isFinite(current) || !Number.isFinite(base) || base <= -100) return null
  return (current - base) / (100 + base) * 100
}

function cashFlow(transaction: Transaction) {
  if (transaction.type === 'deposit') return transaction.amount
  if (transaction.type === 'withdrawal') return -transaction.amount
  return 0
}

function buildSeries(points: HistoryPoint[], flows: Transaction[], opening?: HistoryPoint) {
  const first = points[0]!
  const portfolioBase = opening?.returnPct ?? 0
  const benchmarkBase = (opening ?? first).benchmarkPct
  let netFlows = 0
  let flowIndex = 0
  let highWater = 100
  let highDate = opening?.date ?? first.date
  let maxDrawdownPct = 0
  let drawdownPeakDate: string | null = null
  let drawdownLowDate: string | null = null
  let active = (opening?.value ?? 0) > 0
  const valuedPoints = new Map<string, AnnualPoint>()

  const series = (opening ? [opening, ...points] : points).map((point): AnnualPoint => {
    while (flows[flowIndex] && flows[flowIndex]!.date <= point.date) netFlows += cashFlow(flows[flowIndex++]!)
    if (point.value > 0) active = true
    const returnPct = active ? rebasePct(point.returnPct, portfolioBase) : null
    let drawdownPct: number | null = null
    if (returnPct !== null) {
      const relativeIndex = 100 + returnPct
      if (relativeIndex >= highWater) {
        highWater = relativeIndex
        highDate = point.date
      }
      drawdownPct = (relativeIndex - highWater) / highWater * 100
      if (drawdownPct < maxDrawdownPct) {
        maxDrawdownPct = drawdownPct
        drawdownPeakDate = highDate
        drawdownLowDate = point.date
      }
    }
    const observation = {
      date: point.date, value: point.value, netFlows, flowAdjustedValue: point.value - netFlows,
      returnPct, benchmarkPct: rebasePct(point.benchmarkPct, benchmarkBase), drawdownPct,
    }
    valuedPoints.set(point.date, observation)
    return observation
  })

  return { series, valuedPoints, maxDrawdownPct, drawdownPeakDate, drawdownLowDate }
}

function buildMonths(
  year: number, points: HistoryPoint[], first: HistoryPoint, opening: HistoryPoint | undefined,
  valuedPoints: Map<string, AnnualPoint>, flowsByMonth: Map<number, number>,
) {
  const closings = new Map<number, HistoryPoint>()
  for (const point of points) closings.set(monthOf(point.date), point)

  return Array.from({ length: 12 }, (_, index): AnnualMonth => {
    const month = index + 1
    const last = closings.get(month)
    const netFlows = flowsByMonth.get(month) ?? 0
    if (!last) return { month, date: null, value: null, returnPct: null, benchmarkPct: null, netFlows, partial: false }

    const baseline = month === 1 ? opening : closings.get(month - 1)
    const isInceptionMonth = month === monthOf(first.date)
    const hasCalendarStart = baseline?.date === monthEnd(year, month - 1)
      || (isInceptionMonth && !opening && first.date === `${year}-01-01`)
    const observationsSpanTime = last.date !== (baseline ?? first).date
    const canMeasure = observationsSpanTime && (hasCalendarStart || (isInceptionMonth && !opening))
    const returnPct = canMeasure && valuedPoints.get(last.date)?.returnPct != null
      ? rebasePct(last.returnPct, (baseline ?? opening)?.returnPct ?? 0)
      : null
    const benchmarkPct = canMeasure ? rebasePct(last.benchmarkPct, (baseline ?? first).benchmarkPct) : null

    return {
      month, date: last.date, value: last.value, returnPct, benchmarkPct, netFlows,
      partial: !hasCalendarStart || last.date !== monthEnd(year, month),
    }
  })
}

function annualizedVolatility(returns: number[]) {
  if (returns.length < 3) return null
  const mean = returns.reduce((sum, value) => sum + value, 0) / returns.length
  const squared = returns.reduce((sum, value) => sum + (value - mean) ** 2, 0)
  return Math.sqrt(squared / (returns.length - 1)) * Math.sqrt(12)
}

export function calculateAnnualReport(year: number, history: readonly HistoryPoint[], transactions: readonly Transaction[]): AnnualReport | null {
  const lower = `${year}-01-01`
  const upper = `${year}-12-31`
  const points = history.filter(point => point.date >= lower && point.date <= upper).sort((a, b) => a.date.localeCompare(b.date))
  const first = points[0]
  const last = points.at(-1)
  if (!first || !last) return null

  const opening = history.reduce<HistoryPoint | undefined>((latest, point) =>
    point.date < lower && (!latest || point.date > latest.date) ? point : latest, undefined)
  const partialStart = opening?.date !== `${year - 1}-12-31` && (!opening ? first.date !== lower : true)
  const periodTransactions = transactions.filter(row => row.date >= lower && row.date <= last.date)
  const flows = periodTransactions.filter(row => row.type === 'deposit' || row.type === 'withdrawal').sort((a, b) => a.date.localeCompare(b.date))
  const flowsByMonth = new Map<number, number>()
  let deposits = 0
  let withdrawals = 0
  for (const row of flows) {
    const month = monthOf(row.date)
    flowsByMonth.set(month, (flowsByMonth.get(month) ?? 0) + cashFlow(row))
    if (row.type === 'deposit') deposits += row.amount
    else withdrawals += row.amount
  }

  const { series, valuedPoints, maxDrawdownPct, drawdownPeakDate, drawdownLowDate } = buildSeries(points, flows, opening)
  const months = buildMonths(year, points, first, opening, valuedPoints, flowsByMonth)
  const periodReturns = months.flatMap(month => !month.partial && month.returnPct !== null ? [month.returnPct] : [])
  const closing = series.at(-1)!
  const returnPct = series.filter(point => point.returnPct !== null).length > 1 ? closing.returnPct : null
  const benchmarkPct = series.length > 1 ? closing.benchmarkPct : null
  const inflation = rebasePct(last.inflationPct, (opening ?? first).inflationPct)
  const openingValue = opening?.value ?? 0
  const valueChange = last.value - openingValue
  const buys = periodTransactions.filter(row => row.type === 'buy')
  const sells = periodTransactions.filter(row => row.type === 'sell')

  return {
    year, startDate: partialStart ? first.date : lower, endDate: last.date,
    partialStart, partialEnd: last.date !== upper,
    openingValue, closingValue: last.value, deposits, withdrawals,
    netFlows: deposits - withdrawals, profit: valueChange - deposits + withdrawals, valueChange,
    returnPct, benchmarkPct, excessPct: returnPct !== null && benchmarkPct !== null ? returnPct - benchmarkPct : null,
    realReturnPct: returnPct !== null && inflation !== null ? rebasePct(returnPct, inflation) : null,
    volatilityPct: annualizedVolatility(periodReturns), volatilityMonths: periodReturns.length,
    maxDrawdownPct: returnPct !== null ? maxDrawdownPct : null, drawdownPeakDate, drawdownLowDate,
    positiveMonths: periodReturns.filter(value => value > 1e-8).length,
    negativeMonths: periodReturns.filter(value => value < -1e-8).length,
    ...summarizeTransactionIncome(periodTransactions),
    daysWithValuation: points.length, transactionsCount: periodTransactions.length,
    turnover: [...buys, ...sells].reduce((sum, row) => sum + row.amount, 0),
    buysCount: buys.length, sellsCount: sells.length, series, months,
  }
}
