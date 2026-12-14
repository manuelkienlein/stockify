import type { Asset } from '~/shared/domain/portfolio-data'
import { instrumentApi } from '~/features/catalog/api/instruments'

const pending = new WeakMap<object, Promise<Asset[]>>()

// The complete catalogue is only needed for comparisons, selection and CSV matching.
export function useInstrumentCatalog() {
  const app = useNuxtApp()
  const { user } = useAuth()
  const items = useState<Asset[] | null>('instrument-catalog', () => null)
  const owner = useState<string | undefined>('instrument-catalog-owner')
  const current = computed(() => (owner.value === user.value?.id ? items.value : null))
  const api = instrumentApi(useApiBase())

  function invalidateCatalog() {
    pending.delete(app)
    items.value = null
    owner.value = undefined
  }

  async function loadCatalog() {
    if (current.value) return current.value
    const id = user.value?.id
    if (!id) throw new Error('Die Sitzung ist abgelaufen.')
    const running = pending.get(app)
    if (running) return running
    const request = api
      .catalog()
      .then((rows) => {
        if (user.value?.id !== id || pending.get(app) !== request) throw new Error('Katalogabfrage wurde abgebrochen.')
        owner.value = id
        items.value = rows
        return rows
      })
      .finally(() => {
        if (pending.get(app) === request) pending.delete(app)
      })
    pending.set(app, request)
    return request
  }

  return { catalog: current, loadCatalog, invalidateCatalog, searchCatalog: api.searchCatalog, lookup: api.lookup }
}
