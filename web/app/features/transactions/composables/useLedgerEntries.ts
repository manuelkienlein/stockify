import type { EntryQuery } from '~/features/portfolio/api/stockify-api'
import type { Transaction } from '~/shared/domain/portfolio-data'

export function useLedgerEntries(filters: () => EntryQuery | undefined) {
  const { backendRevision, readTransactions } = usePortfolio()
  const transactions = shallowRef<Transaction[]>([])
  const status = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
  const retry = ref(0)
  watch(
    [filters, backendRevision, retry],
    async ([query], _, onCleanup) => {
      transactions.value = []
      status.value = 'idle'
      if (!query) return
      const controller = new AbortController()
      onCleanup(() => controller.abort())
      status.value = 'loading'
      try {
        const result = await readTransactions(query, controller.signal)
        if (controller.signal.aborted) return
        transactions.value = result
        status.value = 'ready'
      } catch {
        if (!controller.signal.aborted) status.value = 'error'
      }
    },
    { immediate: true },
  )
  return {
    transactions,
    status,
    reload: () => {
      retry.value++
    },
  }
}
