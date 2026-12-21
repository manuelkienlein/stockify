<script setup lang="ts">
import type { PendingSummary } from '~/shared/api/generated/stockify'
import { apiError, createApiClient } from '~/shared/api/http'
import { pagePaths } from '~/shared/utils/page-paths'

const props = defineProps<{ notice?: boolean; isin?: string }>()
const { user } = useAuth()
const { apiBase, backendRevision, refreshBackend } = usePortfolio()
const api = createApiClient(apiBase)
const portfolio = computed(() => user.value?.portfolioId)
const items = ref<PendingSummary[]>([])
const hasOpen = computed(() => items.value.some((item) => item.unresolved > 0))
const message = ref('')
const issue = ref('')
const booking = ref('')
const checking = ref(false)
const revision = ref(0)
watch(
  [portfolio, () => props.isin, backendRevision, revision],
  async ([portfolioId, isin], previous, onCleanup) => {
    let current = true
    onCleanup(() => {
      current = false
    })
    if (portfolioId !== previous?.[0] || isin !== previous?.[1]) {
      items.value = []
      message.value = ''
    }
    issue.value = ''
    if (import.meta.server || !portfolioId) {
      checking.value = false
      return
    }
    checking.value = true
    try {
      const result = await api('listPendingImports', { path: { portfolioId }, query: { isin } })
      if (current) items.value = result
    } catch (e) {
      if (current) issue.value = apiError(e)
    } finally {
      if (current) checking.value = false
    }
  },
  { immediate: true },
)
async function resume({ id, unresolved }: PendingSummary) {
  const portfolioId = portfolio.value
  if (!portfolioId || booking.value || checking.value) return
  booking.value = id
  message.value = ''
  try {
    const r = await api('retryImport', { path: { portfolioId, id }, query: { allowPartial: unresolved > 0 } })
    if (portfolioId !== portfolio.value) return
    if (!r.pending) items.value = items.value.filter((item) => item.id !== id)
    message.value = [
      r.added + ' gebucht',
      r.pending ? r.pending + ' weiterhin vorgemerkt' : '',
      r.duplicates ? r.duplicates + ' Duplikate' : '',
      r.conflicts ? r.conflicts + ' Konflikte' : '',
    ]
      .filter(Boolean)
      .join(' · ')
    const previousRevision = backendRevision.value
    await refreshBackend()
    if (backendRevision.value === previousRevision) revision.value++
  } catch (e) {
    if (portfolioId === portfolio.value) {
      message.value = apiError(e)
      revision.value++
    }
  } finally {
    booking.value = ''
  }
}
</script>
<template>
  <template v-if="notice">
    <p v-if="issue" role="status" class="text-sm text-muted">
      Vorgemerkte Importe konnten nicht geprüft werden.
      <UButton size="sm" variant="link" @click="revision++">Erneut prüfen</UButton>
    </p>
    <UAlert
      v-else-if="items.length"
      color="info"
      variant="subtle"
      icon="i-lucide-file-clock"
      :title="isin ? 'Buchungen für dieses Wertpapier sind vorgemerkt' : 'In deinem Depot sind Importe vorgemerkt'"
      :description="
        isin
          ? 'Bestand und Dividenden berücksichtigen diese Vorgänge erst, wenn du den Import unter Transaktionen bestätigst.'
          : 'Prüfe die Zuordnungen und übernimm die passenden Buchungen unter Transaktionen.'
      "
      :actions="[{ label: 'Zu den Importen', to: pagePaths.transactions, variant: 'outline' }]"
    />
  </template>
  <section v-else-if="items.length || message || issue" class="surface p-4 grid gap-3">
    <div class="flex flex-wrap items-center justify-between gap-2">
      <h2>Vorgemerkte Importe</h2>
      <UButton
        v-if="hasOpen || issue"
        color="neutral"
        variant="outline"
        icon="i-lucide-refresh-cw"
        :loading="checking"
        :disabled="!!booking"
        @click="revision++"
        >Erneut abgleichen</UButton
      >
    </div>
    <p v-if="issue" role="alert" class="text-error">{{ issue }}</p>
    <p v-if="message" role="status">{{ message }}</p>
    <div v-for="item in items" :key="item.id" class="flex flex-wrap items-center gap-2">
      <div class="grow wrap-anywhere">
        <strong>{{ item.filename }}</strong> · {{ item.bookings }} {{ item.bookings === 1 ? 'Buchung' : 'Buchungen' }}
        <p class="text-sm text-muted" v-if="item.unresolved">
          {{ item.matched }} von {{ item.matched + item.unresolved }} zugeordnet · {{ item.unresolved }}
          {{ item.unresolved === 1 ? 'Zuordnung offen' : 'Zuordnungen offen' }}
        </p>
        <p class="text-sm text-positive" v-else>Alle Instrumente zugeordnet · Bereit zum Buchen</p>
      </div>
      <UButton
        v-if="!item.unresolved || item.matched"
        :disabled="!!booking || checking || !!issue"
        :loading="booking === item.id"
        @click="resume(item)"
      >
        {{ item.unresolved ? 'Zugeordnete Vorgänge buchen' : 'Import fortsetzen' }}
      </UButton>
    </div>
    <div
      v-if="hasOpen || (items.length && user?.role === 'ADMIN')"
      class="flex flex-wrap gap-2 items-center justify-end"
    >
      <p v-if="hasOpen" class="text-sm text-muted grow">
        Stockify ordnet passende ISINs automatisch zu. Offene Vorgänge bleiben beim Buchen vorgemerkt.
        <template v-if="user?.role !== 'ADMIN'">Die Verwaltung kann fehlende Instrumente ergänzen.</template>
      </p>
      <UButton
        v-if="user?.role === 'ADMIN'"
        :to="pagePaths.instrumentMappings"
        variant="outline"
        trailing-icon="i-lucide-arrow-right"
      >
        Zuordnungen prüfen
      </UButton>
    </div>
  </section>
</template>
