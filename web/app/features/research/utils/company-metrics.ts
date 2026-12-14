import type { FinancialPeriod } from '../api/research-backend'

export const companyMetrics = [
  { key: 'revenue', label: 'Umsatz', unit: 'amount' },
  { key: 'revenueGrowth', label: 'Umsatzwachstum zum Vorjahr', unit: '%' },
  { key: 'operatingIncome', label: 'Operatives Ergebnis', unit: 'amount' },
  { key: 'operatingMargin', label: 'Operative Marge', unit: '%' },
  { key: 'netIncome', label: 'Nettogewinn', unit: 'amount' },
  { key: 'netMargin', label: 'Nettomarge', unit: '%' },
  { key: 'freeCashFlow', label: 'Freier Cashflow', unit: 'amount' },
  { key: 'freeCashFlowMargin', label: 'Free-Cashflow-Marge', unit: '%' },
  { key: 'totalAssets', label: 'Bilanzsumme', unit: 'amount' },
  { key: 'eps', label: 'Gewinn je Aktie', unit: 'perShare' },
  { key: 'pe', label: 'Kurs-Gewinn-Verhältnis (KGV)', unit: '×' },
  { key: 'bookValuePerShare', label: 'Buchwert je Aktie', unit: 'perShare' },
  { key: 'priceBook', label: 'Kurs-Buchwert-Verhältnis (KBV)', unit: '×' },
  { key: 'dividendPerShare', label: 'Dividende je Aktie', unit: 'perShare' },
  { key: 'dividendYield', label: 'Dividendenrendite zum Jahresende', unit: '%' },
] as const

export type CompanyMetric = (typeof companyMetrics)[number]

export function financialValue(key: CompanyMetric['key'], row: FinancialPeriod, prior?: FinancialPeriod) {
  const reported = row[key] == null ? null : Number(row[key])
  if (key === 'dividendYield' && row.fiscalPeriod !== 'FY') return null
  if (reported != null) return reported
  if (key === 'pe') {
    if (row.yearEndPe != null) return Number(row.yearEndPe)
    return row.fiscalPeriod === 'FY' && Number(row.periodEndClose) > 0 && Number(row.eps) > 0
      ? Number(row.periodEndClose) / Number(row.eps)
      : null
  }
  if (key === 'priceBook') {
    return Number(row.periodEndClose) > 0 && Number(row.bookValuePerShare) > 0
      ? Number(row.periodEndClose) / Number(row.bookValuePerShare)
      : null
  }
  if (key === 'dividendYield') {
    return row.dividendPerShare != null && Number(row.periodEndClose) > 0
      ? (100 * Number(row.dividendPerShare)) / Number(row.periodEndClose)
      : null
  }
  if (key === 'operatingMargin' || key === 'netMargin' || key === 'freeCashFlowMargin') {
    const numerator = {
      operatingMargin: row.operatingIncome,
      netMargin: row.netIncome,
      freeCashFlowMargin: row.freeCashFlow,
    }[key]
    return Number(row.revenue) > 0 && numerator != null ? (100 * Number(numerator)) / Number(row.revenue) : null
  }
  if (key === 'revenueGrowth') {
    if (
      !prior ||
      prior.fiscalYear + 1 !== row.fiscalYear ||
      prior.fiscalPeriod !== row.fiscalPeriod ||
      prior.source !== row.source ||
      prior.currency !== row.currency ||
      !(Number(prior.revenue) > 0) ||
      row.revenue == null
    )
      return null
    return 100 * (Number(row.revenue) / Number(prior.revenue) - 1)
  }
  return null
}
