import type { PriceAlertQuote, PriceAlertRule } from '../../../shared/api/generated/stockify'

export const alertRules = {
  AT_OR_ABOVE: { label: 'Kurs erreicht oder überschreitet', icon: 'i-lucide-trending-up' },
  AT_OR_BELOW: { label: 'Kurs erreicht oder unterschreitet', icon: 'i-lucide-trending-down' },
  DRAWDOWN: { label: 'Rückgang vom 52-Wochen-Hoch', icon: 'i-lucide-chart-no-axes-combined' },
} satisfies Record<PriceAlertRule, { label: string; icon: string }>

// Compare using the same 18 decimal places as Core, including at the exact boundary.
const scale = 10n ** 18n
function units(value: string) {
  const [whole, fraction = ''] = value.split('.')
  return BigInt(whole + fraction.padEnd(18, '0'))
}

export function thresholdInput(value: string, rule: PriceAlertRule) {
  const text = value.trim().replace(',', '.')
  if (!/^\d{1,20}(?:\.\d{1,18})?$/.test(text)) return null
  const amount = units(text)
  if (amount <= 0n || (rule === 'DRAWDOWN' && amount >= 100n * scale)) return null
  return text
}

export function alertPreview(quote: PriceAlertQuote, rule: PriceAlertRule, threshold: string) {
  if (quote.close == null) return null
  let target = units(threshold)
  if (rule === 'DRAWDOWN') {
    if (!quote.peak || units(quote.peak) === 0n) return null
    target = (units(quote.peak) * (100n * scale - target)) / (100n * scale)
  }
  const digits = (target % scale).toString().padStart(18, '0').replace(/0+$/, '')
  return {
    triggered: rule === 'AT_OR_ABOVE' ? units(quote.close) >= target : units(quote.close) <= target,
    target: (target / scale).toString() + (digits ? '.' + digits : ''),
  }
}

export function priceText(value: string, currency: string) {
  return value.replace('.', ',') + ' ' + currency
}
