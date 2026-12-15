import type { Summary } from '~/shared/api/generated/stockify'
import { money as formatAmount } from '~/shared/utils/format'

export function usePortfolioCurrency() {
  const snapshot = useState<Summary | null>('portfolio-server-summary', () => null)
  const baseCurrency = computed(() => snapshot.value?.currency ?? 'EUR')
  function money(value: number | null, decimals?: number, currency = baseCurrency.value) {
    return formatAmount(value, decimals, currency)
  }
  function signedMoney(value: number | null) {
    return (value !== null && value > 0 ? '+' : '') + money(value)
  }
  return { baseCurrency, money, signedMoney }
}
