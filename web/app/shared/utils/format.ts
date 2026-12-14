export function numberFormat(value: number | null, decimals = 2) {
  if (value === null) return '–'
  return new Intl.NumberFormat('de-DE', {
    minimumFractionDigits: decimals,
    maximumFractionDigits: decimals,
  }).format(value)
}

export function money(value: number | null, decimals = 2, currency = 'EUR') {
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
