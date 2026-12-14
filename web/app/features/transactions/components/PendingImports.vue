<script setup lang="ts">
import type { PendingSummary } from '~/shared/api/generated/stockify'
import { apiError, createApiClient } from '~/shared/api/http'
const { user } = useAuth()
const { apiBase, backendRevision, refreshBackend } = usePortfolio()
const api = createApiClient(apiBase)
const portfolio = computed(() => user.value?.portfolioId)
const items = ref<PendingSummary[]>([])
const message = ref('')
const busy = ref(false)
const revision = ref(0)
watch(
  [portfolio, backendRevision, revision],
  async (_, __, onCleanup) => {
    let current = true
    onCleanup(() => {
      current = false
    })
    items.value = []
    if (!busy.value) message.value = ''
    if (import.meta.server || !user.value) return
    try {
      const result = await api('listPendingImports', { path: { portfolioId: user.value.portfolioId } })
      if (current) items.value = result
    } catch (e) {
      if (current) message.value = apiError(e)
    }
  },
  { immediate: true },
)
async function resume(id: string) {
  if (!portfolio.value || busy.value) return
  busy.value = true
  try {
    const r = await api('retryImport', { path: { portfolioId: portfolio.value, id } })
    message.value = r.added + ' gebucht · ' + r.duplicates + ' Duplikate · ' + r.conflicts + ' Konflikte'
    await refreshBackend()
  } catch (e) {
    message.value = apiError(e)
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <section v-if="items.length || message" class="surface p-4 grid gap-2">
    <h2>Vorgemerkte Importe</h2>
    <p v-if="message" role="status">{{ message }}</p>
    <div v-for="item in items" :key="item.id" class="flex flex-wrap items-center gap-2">
      <div class="grow wrap-anywhere">
        <strong>{{ item.filename }}</strong>
        <template v-if="item.bookings != null">
          · {{ item.bookings }} {{ item.bookings === 1 ? 'Buchung' : 'Buchungen' }}</template
        >
        <p class="text-sm" v-if="item.unresolved">
          Wartet auf die Verwaltung · {{ item.unresolved }}
          {{ item.unresolved === 1 ? 'Zuordnung offen' : 'Zuordnungen offen' }}
        </p>
        <p class="text-sm text-positive" v-else-if="item.unresolved === 0">Bereit zum Buchen</p>
      </div>
      <UButton v-if="item.unresolved" color="neutral" variant="outline" :disabled="busy" @click="revision++"
        >Status prüfen</UButton
      >
      <UButton variant="outline" :disabled="busy" @click="resume(item.id)">{{
        item.unresolved ? 'Zuordnung prüfen und buchen' : 'Import fortsetzen'
      }}</UButton>
    </div>
  </section>
</template>
