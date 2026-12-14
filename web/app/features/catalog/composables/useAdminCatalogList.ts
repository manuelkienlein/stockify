import { instrumentApi } from '~/features/catalog/api/instruments'
import { apiError } from '~/shared/api/http'
import type { Asset } from '~/shared/domain/portfolio-data'

export function useAdminCatalogList() {
  const apiBase = useApiBase()
  const api = instrumentApi(apiBase)
  const items = shallowRef<Asset[]>([])
  const loading = ref(true)
  const error = ref('')
  const search = ref('')
  const visible = computed(() => {
    const term = search.value.trim().toLocaleLowerCase('de')
    return items.value.filter((item) =>
      [item.name, item.symbol, item.isin, item.category].some((value) => value.toLocaleLowerCase('de').includes(term)),
    )
  })
  async function load() {
    error.value = ''
    loading.value = true
    try {
      items.value = await api.catalog()
    } catch (e) {
      error.value = apiError(e)
    } finally {
      loading.value = false
    }
  }
  onMounted(load)
  return { items, loading, error, search, visible, load }
}
