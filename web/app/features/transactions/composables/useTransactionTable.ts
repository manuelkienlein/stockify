import { ledgerFilters } from '~/features/portfolio/api/stockify-api'
import type { Transaction } from '~/shared/domain/portfolio-data'
import { exportTransactionCsv } from '~/features/transactions/utils/transaction-csv'
import { apiError } from '~/shared/api/http'

export function useTransactionTable() {
  const { assets, backendRevision, readTransactionPage, readTransactions, readLatestImport } = usePortfolio()
  const toast = useToast()
  const term = ref('')
  const kind = ref('all')
  const year = ref('all')
  const page = ref(1)
  const perPage = 10
  const retry = ref(0)
  const total = ref(0)
  const netAmount = ref<number | null>(null)
  const loading = ref(false)
  const exporting = ref(false)
  const error = ref('')
  const visibleRows = shallowRef<Transaction[]>([])
  const lastBrokerImport = shallowRef<Awaited<ReturnType<typeof readLatestImport>>>()
  const filters = computed(() => ledgerFilters(term.value, kind.value, year.value))
  const pageCount = computed(() => Math.max(1, Math.ceil(total.value / perPage)))
  const filteredRange = computed(
    () => `${(page.value - 1) * perPage + 1}–${Math.min(total.value, page.value * perPage)} von ${total.value}`,
  )

  watch(
    backendRevision,
    async (_, __, onCleanup) => {
      let current = true
      onCleanup(() => {
        current = false
      })
      try {
        const latest = await readLatestImport()
        if (current) lastBrokerImport.value = latest
      } catch {
        if (current) lastBrokerImport.value = null
      }
    },
    { immediate: true },
  )

  watch(filters, () => {
    page.value = 1
  })
  watch(
    [filters, page, backendRevision, retry],
    ([query, index], previous, onCleanup) => {
      const controller = new AbortController()
      loading.value = true
      error.value = ''
      const timer = setTimeout(
        async () => {
          try {
            const result = await readTransactionPage(
              { ...query, limit: perPage, offset: (index - 1) * perPage, newestFirst: true },
              controller.signal,
            )
            if (controller.signal.aborted) return
            total.value = result.total
            netAmount.value = result.netAmount == null ? null : Number(result.netAmount)
            visibleRows.value = result.items
            if (index > pageCount.value) page.value = pageCount.value
          } catch (e) {
            if (!controller.signal.aborted) error.value = apiError(e)
          } finally {
            if (!controller.signal.aborted) loading.value = false
          }
        },
        query.q && query.q !== previous[0]?.q ? 220 : 0,
      )
      onCleanup(() => {
        clearTimeout(timer)
        controller.abort()
      })
    },
    { immediate: true },
  )

  const download = new AbortController()
  onScopeDispose(() => download.abort())
  const { baseCurrency } = usePortfolioCurrency()
  async function exportRows() {
    if (!total.value || exporting.value || loading.value || error.value) return
    exporting.value = true
    try {
      const rows = await readTransactions(filters.value, download.signal)
      if (download.signal.aborted) return
      const blob = new Blob([exportTransactionCsv(rows, assets.value, baseCurrency.value)], {
        type: 'text/csv;charset=utf-8',
      })
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = 'stockify-transactions.csv'
      link.click()
      setTimeout(() => URL.revokeObjectURL(url), 1000)
      toast.add({
        title: 'CSV exportiert',
        description: `${rows.length} Buchungen in der Auswahl`,
        icon: 'i-lucide-download',
      })
    } catch (e) {
      if (!download.signal.aborted)
        toast.add({ title: 'Export fehlgeschlagen', description: apiError(e), color: 'error' })
    } finally {
      exporting.value = false
    }
  }

  return {
    term,
    kind,
    year,
    page,
    total,
    pageCount,
    filteredRange,
    netAmount,
    visibleRows,
    lastBrokerImport,
    loading,
    exporting,
    error,
    exportRows,
    reload: () => {
      retry.value++
    },
  }
}
