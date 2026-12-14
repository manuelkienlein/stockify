<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import type { ApiAnnualComparison } from '~/features/portfolio/api/portfolio-api-model'

const { backendRevision, readAnnualComparison } = usePortfolio()
const comparison = shallowRef<ApiAnnualComparison[]>([])
const comparisonStatus = ref<'loading' | 'ready' | 'error'>('loading')
const comparisonRetry = ref(0)

watch(
  [backendRevision, comparisonRetry],
  async (_, __, onCleanup) => {
    const request = new AbortController()
    onCleanup(() => request.abort())
    comparisonStatus.value = 'loading'
    try {
      const result = await readAnnualComparison(request.signal)
      if (request.signal.aborted) return
      comparison.value = result
      comparisonStatus.value = 'ready'
    } catch {
      if (!request.signal.aborted) comparisonStatus.value = 'error'
    }
  },
  { immediate: true },
)
</script>

<template>
  <div>
    <p v-if="comparisonStatus === 'loading'" class="surface empty-state" role="status">
      Die Jahresübersicht wird geladen …
    </p>
    <UAlert
      v-else-if="comparisonStatus === 'error'"
      color="warning"
      variant="subtle"
      title="Jahresübersicht konnte nicht geladen werden"
    >
      <template #actions>
        <UButton size="sm" color="neutral" variant="outline" @click="comparisonRetry++">Erneut laden</UButton>
        <UButton v-if="$route.params.year" :to="pagePaths.annualReports" size="sm" color="neutral" variant="link"
          >Zum Jahresvergleich</UButton
        >
      </template>
    </UAlert>
    <NuxtPage v-else :comparison="comparison" />
  </div>
</template>
