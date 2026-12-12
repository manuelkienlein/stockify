import { catalogClient } from '~/utils/catalog'

export function useCurrencyCodes() {
  const api = catalogClient(usePortfolio().apiBase)
  const currencies = useState<string[]>('currency-codes', () => ['EUR'])
  async function loadCurrencies() {
    if (currencies.value.length > 1) return
    const refs = await api<{ currencies: { code: string }[] }>('/api/v1/catalog/references')
    currencies.value = refs.currencies.map(item => item.code).filter(Boolean).sort()
  }
  return { currencies, loadCurrencies }
}
