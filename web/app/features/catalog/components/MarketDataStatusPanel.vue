<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import type { MarketDataSchedule, MarketDataStatus } from '~/shared/api/generated/stockify'

const props = defineProps<{ revision: number }>()
const api = catalogClient(useApiBase())
const status = shallowRef<MarketDataStatus>()
const budget = computed(() => status.value?.eodhd)
const unavailable = ref(false)
const datasets: Record<MarketDataSchedule['dataset'], string> = {
  prices: 'Kurse und Splits',
  fx: 'Wechselkurse',
  fundamentals: 'Finanzberichte',
  metadata: 'Stammdaten',
}
const providers: Record<MarketDataSchedule['provider'], string> = {
  eodhd: 'EODHD',
  ecb: 'EZB',
  sec: 'SEC',
}
const dateTime = new Intl.DateTimeFormat('de-DE', { dateStyle: 'short', timeStyle: 'short' })
const format = (value: string) => dateTime.format(new Date(value))
let request: AbortController | undefined
let timer: number | undefined

async function load() {
  window.clearTimeout(timer)
  request?.abort()
  const controller = new AbortController()
  request = controller
  try {
    const data = await api('getMarketDataStatus', { signal: controller.signal })
    if (controller.signal.aborted) return
    status.value = data
    unavailable.value = false
    const active = data.sync.some((item) => item.running || item.queued)
    timer = window.setTimeout(load, active ? 15_000 : 60_000)
  } catch {
    if (controller.signal.aborted) return
    unavailable.value = true
    timer = window.setTimeout(load, 60_000)
  }
}

onMounted(load)
watch(() => props.revision, load)
onBeforeUnmount(() => {
  request?.abort()
  window.clearTimeout(timer)
})
</script>

<template>
  <section class="surface provider-status" aria-label="Anbieterabrufe in Market Data">
    <div class="summary">
      <h2>Anbieterabrufe in Market Data</h2>
      <span v-if="status" class="text-muted">Stand {{ format(status.asOf) }}</span>
    </div>
    <div v-if="unavailable" class="summary" role="status">
      <span class="text-error">Der aktuelle Status von Market Data ist nicht verfügbar.</span>
      <UButton size="sm" variant="outline" @click="load">Erneut versuchen</UButton>
    </div>
    <p v-else-if="!status" role="status">Anbieterstatus wird geladen …</p>
    <template v-if="status && budget">
      <div class="overview">
        <div>
          <strong>EODHD · {{ budget.remaining }} Einheiten übrig</strong>
          <p>{{ budget.unitsUsedToday }} von {{ budget.dailyLimit }} verbraucht · {{ budget.reserve }} reserviert</p>
          <p class="text-muted">
            Seit 00:00 UTC · {{ budget.priceUnits }} für Kurse und Splits · {{ budget.fundamentalUnits }} für Berichte
            und Stammdaten
          </p>
          <p v-if="budget.blockedUntil" class="text-error">Gesperrt bis {{ format(budget.blockedUntil) }}</p>
        </div>
        <div>
          <strong>{{ status.duePriceFeeds }} Kursabrufe fällig</strong>
          <p>{{ status.dueSplitChecks }} Split-Prüfungen fällig</p>
          <p class="text-muted">
            {{ status.activePriceFeeds }} aktive Kursquellen · {{ status.stalePriceFeeds }} veraltet
          </p>
        </div>
      </div>
      <div class="schedule">
        <table aria-label="Zeitplan und gespeicherter Verlauf der Anbieterabrufe">
          <thead>
            <tr>
              <th>Quelle</th>
              <th>Letzter erfolgreicher Abruf</th>
              <th>Nächster Start</th>
              <th>Fehlgeschlagene Abrufe</th>
              <th>Unvollständige Läufe</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in status.sync" :key="item.dataset + '/' + item.provider">
              <th scope="row">
                {{ datasets[item.dataset] }} · {{ providers[item.provider] }}
                <UBadge v-if="item.running || item.queued" variant="subtle">{{
                  item.running ? 'Läuft' : 'Vorgemerkt'
                }}</UBadge>
              </th>
              <td data-label="Letzter Erfolg">{{ item.lastSuccessfulRun ? format(item.lastSuccessfulRun) : '–' }}</td>
              <td data-label="Nächster Start">
                <span v-if="item.dataset === 'metadata' && !item.enabled">Nur manuell</span>
                <span v-else>{{
                  !item.enabled ? 'Deaktiviert' : item.nextScheduledAt ? format(item.nextScheduledAt) : '–'
                }}</span>
              </td>
              <td data-label="Fehlgeschlagene Abrufe">{{ item.failedRuns }}</td>
              <td data-label="Läufe">
                {{ item.partial }} teilweise · {{ item.deferred }} verschoben
                <div v-if="item.lastFailure" class="text-muted">
                  Letzter Teil- oder Fehllauf {{ format(item.lastFailure) }}
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="text-muted">
        Fehler und unvollständige Läufe beziehen sich auf den gespeicherten Verlauf. Zeiten werden in deiner lokalen
        Zeitzone angezeigt.
      </p>
    </template>
  </section>
</template>

<style scoped>
.provider-status {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  min-width: 0;
  gap: 0.75rem;
  padding: 1rem;
  font-size: 0.875rem;
}
.summary {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 0.5rem;
}
.overview {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 19rem), 1fr));
  gap: 0.75rem;
}
.schedule {
  overflow-x: auto;
}
table {
  width: 100%;
}
th,
td {
  padding: 0.45rem 0.6rem;
  text-align: left;
  border-bottom: 1px solid var(--line);
}
thead th {
  color: var(--muted);
  font-weight: 500;
}
tbody th,
td {
  white-space: nowrap;
}
@media (max-width: 48rem) {
  table,
  tbody,
  tr,
  th,
  td {
    display: block;
  }
  thead {
    position: absolute;
    clip-path: inset(50%);
    width: 1px;
    height: 1px;
    overflow: hidden;
  }
  tr {
    padding: 0.5rem 0;
    border-top: 1px solid var(--line);
  }
  th,
  td {
    padding: 0.15rem 0;
    white-space: normal;
    border: 0;
  }
  td::before {
    content: attr(data-label) ' ';
    color: var(--muted);
  }
}
</style>
