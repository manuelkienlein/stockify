import { catalogClient } from '~/features/catalog/api/catalog'
import {
  catalogRows,
  datasets,
  subscriptionKeys,
  updateSubscription,
  type RemoteRow,
} from '~/features/catalog/utils/market-selection'
import type { CatalogSelection, PullStatus } from '~/shared/api/generated/stockify'
import { apiError } from '~/shared/api/http'

// Both tabs use the same catalog snapshot, including the locally saved selection.
export function useMarketCatalog(onStatus: (status: PullStatus) => void, refresh: () => void) {
  const api = catalogClient(useApiBase())
  const { assets, overview } = usePortfolio()
  const toast = useToast()
  const data = shallowRef<CatalogSelection>()
  const issue = ref('')
  const loading = ref(false)
  const saving = ref(false)
  const rows = computed(() => {
    if (!data.value) return { instruments: [], pairs: [], currencies: [] }
    const ids = new Set(overview.value?.instrumentIds)
    return catalogRows(
      data.value,
      assets.value.filter((a) => ids.has(a.id)),
    )
  })
  const allRows = computed(() => Object.values(rows.value).flat())
  const instruments = computed(() => new Map(rows.value.instruments.map((row) => [row.key, row])))
  const active = computed(() =>
    data.value ? subscriptionKeys(data.value.subscription, allRows.value) : new Set<string>(),
  )

  let request: AbortController | undefined
  const lifetime = new AbortController()
  onBeforeUnmount(() => {
    request?.abort()
    lifetime.abort()
  })
  async function load() {
    request?.abort()
    const current = new AbortController()
    request = current
    loading.value = true
    issue.value = ''
    try {
      const result = await api('getRemoteCatalog', { signal: current.signal })
      if (!current.signal.aborted) data.value = result
    } catch (e) {
      if (!current.signal.aborted) issue.value = apiError(e)
    } finally {
      if (!current.signal.aborted) loading.value = false
    }
  }

  async function change(changed: RemoteRow[] | 'all', enabled: boolean) {
    if (!data.value || saving.value || loading.value || issue.value) return
    const previous = data.value.subscription
    const selection = updateSubscription(previous, allRows.value, changed, enabled)
    const prompts: string[] = []
    if (changed === 'all')
      prompts.push(
        enabled
          ? 'Den gesamten Katalog mit allen Instrumenten, Wechselkursen und Währungen laden und auch künftige Einträge synchronisieren?'
          : 'Alle automatischen Market-Data-Abrufe stoppen? Lokale Daten bleiben erhalten.',
      )
    if (previous.all && !selection.all && changed !== 'all')
      prompts.push(
        'Damit wird die Gesamtauswahl zur Einzelauswahl. Künftige Einträge kommen nicht mehr automatisch hinzu.',
      )
    if (enabled && previous.dataset !== 'ALL' && changed !== 'all' && active.value.size)
      prompts.push(
        'Für die bisherige Auswahl („' +
          datasets[previous.dataset] +
          '“) werden künftig ebenfalls alle Daten abgerufen.',
      )
    if (prompts.length && !window.confirm(prompts.join(' '))) return
    saving.value = true
    try {
      const status = await api('changeMarketSubscription', {
        body: { previous, selection },
        signal: lifetime.signal,
      })
      data.value = { ...data.value, subscription: selection }
      onStatus(status)
      toast.add({
        title: enabled ? 'Abruf vorgemerkt' : 'Automatischer Abgleich beendet',
        description: enabled
          ? status.nextScheduledAt
            ? 'Die Auswahl wird künftig regelmäßig aktualisiert.'
            : 'Der Zeitplan ist in Core deaktiviert.'
          : 'Lokale Daten bleiben erhalten.',
        color: 'success',
      })
    } catch (e) {
      if (lifetime.signal.aborted) return
      toast.add({ title: apiError(e), color: 'error' })
      refresh()
    } finally {
      saving.value = false
    }
  }
  return { data, issue, loading, saving, rows, active, instruments, load, change }
}
