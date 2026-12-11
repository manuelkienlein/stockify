import { stockifyApi } from '~/utils/stockify-api'
import { catalogError } from '~/utils/catalog'
import type { Asset } from '~/utils/portfolio-data'

export function useAdminCatalogList() {
  const { apiBase } = usePortfolio()
  const api = stockifyApi(apiBase)
  const items = shallowRef<Asset[]>([])
  const loading = ref(true)
  const error = ref('')
  const search = ref('')
  const visible = computed(() => {
    const term = search.value.trim().toLocaleLowerCase('de')
    return items.value.filter(item => [item.name, item.symbol, item.isin, item.category].some(value => value.toLocaleLowerCase('de').includes(term)))
  })
  async function load() {
    error.value = ''
    loading.value = true
    try { items.value = await api.catalog() }
    catch (e) { error.value = catalogError(e) }
    finally { loading.value = false }
  }
  onMounted(load)
  return { items, loading, error, search, visible, load }
}
