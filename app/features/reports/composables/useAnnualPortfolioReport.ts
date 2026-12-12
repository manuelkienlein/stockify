import type { MaybeRefOrGetter } from 'vue'
import type { ApiAnnualReport } from '~/features/portfolio/api/portfolio-api-model'

export function useAnnualPortfolioReport(year: MaybeRefOrGetter<number | undefined>) {
  const { backendRevision, readAnnualReport } = usePortfolio()
  const report = shallowRef<ApiAnnualReport>()
  const status = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
  const retry = ref(0)

  watch(
    [() => toValue(year), backendRevision, retry],
    async ([selected], _, onCleanup) => {
      report.value = undefined
      status.value = 'idle'
      if (selected === undefined) return

      const request = new AbortController()
      onCleanup(() => request.abort())
      status.value = 'loading'
      try {
        const result = await readAnnualReport(selected, request.signal)
        if (request.signal.aborted) return
        report.value = result
        status.value = 'ready'
      } catch {
        if (!request.signal.aborted) status.value = 'error'
      }
    },
    { immediate: true },
  )

  return {
    report,
    status,
    reload: () => {
      retry.value++
    },
  }
}
