import type { References } from '~/shared/api/generated/stockify'
import { catalogClient } from '~/features/catalog/api/catalog'

export function useCurrencyCodes() {
  const api = catalogClient(useApiBase())
  const currencies = useState<string[]>('currency-codes', () => ['EUR'])
  async function loadCurrencies() {
    if (currencies.value.length > 1) return
    const refs = await api<References>('/api/v1/catalog/references')
    currencies.value = refs.currencies
      .map((item) => item.code)
      .filter(Boolean)
      .sort()
  }
  return { currencies, loadCurrencies }
}
