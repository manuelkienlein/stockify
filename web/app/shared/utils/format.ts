export function numberFormat(value: number | null, decimals = 2) {
  if (value === null) return '–'
  return new Intl.NumberFormat('de-DE', {
    minimumFractionDigits: decimals,
    maximumFractionDigits: decimals,
  }).format(value)
}

// Settlement precision matches LedgerValidation.cashScale. Browser defaults
// differ from ledger precision for currencies such as IQD and HUF.
const cashDigits = new Map<string, number>([
  ...'BIF CLP DJF GNF ISK JPY KMF KRW PYG RWF UGX UYI VND VUV XAF XOF XPF'.split(' ').map((code) => [code, 0] as const),
  ...'BHD IQD JOD KWD LYD OMR TND'.split(' ').map((code) => [code, 3] as const),
  ['CLF', 4],
  ['UYW', 4],
])

export function cashScale(currency: string) {
  return cashDigits.get(currency) ?? 2
}

export function money(value: number | null, decimals?: number, currency = 'EUR') {
  decimals ??= cashScale(currency)
  if (value === null) return '–'
  if (currency === 'GBX') return `${numberFormat(value, decimals)} GBp`
  return new Intl.NumberFormat('de-DE', {
    style: 'currency',
    currency,
    minimumFractionDigits: decimals,
    maximumFractionDigits: decimals,
  }).format(value)
}

export function signedMoney(value: number | null) {
  return `${value !== null && value > 0 ? '+' : ''}${money(value)}`
}

export function percent(value: number | null, decimals = 2, signed = false) {
  if (value === null) return '–'
  return new Intl.NumberFormat('de-DE', {
    style: 'percent',
    signDisplay: signed ? 'exceptZero' : 'auto',
    minimumFractionDigits: decimals,
    maximumFractionDigits: decimals,
  }).format(value / 100)
}

export function shortDate(value: string) {
  return new Intl.DateTimeFormat('de-DE', { day: '2-digit', month: 'short', timeZone: 'UTC' }).format(
    new Date(`${value.slice(0, 10)}T00:00:00Z`),
  )
}

export function longDate(value: string) {
  return new Intl.DateTimeFormat('de-DE', { dateStyle: 'medium', timeZone: 'UTC' }).format(
    new Date(`${value.slice(0, 10)}T00:00:00Z`),
  )
}

export function tone(value: number | null) {
  if (value === null) return ''
  return value > 0 ? 'text-positive' : value < 0 ? 'text-negative' : ''
}
