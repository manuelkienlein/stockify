<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { longDate, money } from '~/shared/utils/format'
import type { Mode, MarketData as Instrument, BatchRun as Run, Overview } from '~/shared/api/generated/stockify'

const modeLabel: Record<Mode, string> = {
  PRICES: 'Tageskurse · EODHD',
  SEC_REPORTS: 'Jahres- und Quartalsberichte · SEC EDGAR',
  EODHD_REPORTS: 'Jahresberichte · EODHD',
}
const typeLabel: Record<string, string> = {
  STOCK: 'Aktie',
  ETF: 'ETF',
  BOND_ETF: 'Anleihen-ETF',
  FUND: 'Fonds',
  ETC: 'ETC',
  CRYPTO: 'Krypto',
}
const dateTime = new Intl.DateTimeFormat('de-DE', { dateStyle: 'short', timeStyle: 'short' })
const api = catalogClient(useApiBase())
const path = '/api/v1/admin/market-data'
const controller = new AbortController()
const overview = shallowRef<Overview>()
const run = shallowRef<Run | null>(null)
const loading = ref(true)
const starting = ref(false)
const mode = ref<Mode>('PRICES')
const search = ref('')
const filter = ref('all')
const issue = ref('')
const pollingIssue = ref('')
const selected = shallowRef(new Set<string>())
let timer: number | undefined

useSeoMeta({ title: 'Datenabrufe | Stockify' })

const items = computed(() =>
  (overview.value?.instruments ?? []).map(({ instrument, availableModes }) => ({ ...instrument, availableModes })),
)
const eligible = computed(() => items.value.filter((row) => row.availableModes.includes(mode.value)))
const configured = computed(() =>
  mode.value === 'SEC_REPORTS' ? overview.value?.secConfigured : overview.value?.eodhdConfigured,
)
const visible = computed(() => {
  const term = search.value.trim().toLocaleLowerCase('de')
  const staleDate = new Date(Date.now() - 7 * 86400_000).toISOString().slice(0, 10)
  return items.value.filter((row) => {
    if (filter.value === 'cik' && !row.pendingSecCik) return false
    if (filter.value === 'eligible' && !row.availableModes.includes(mode.value)) return false
    if (filter.value === 'missing' && row.latestQuote) return false
    if (filter.value === 'stale' && (!row.latestQuote || row.latestQuote.date >= staleDate)) return false
    return [row.name, row.symbol, row.isin, row.providerSymbol, row.pendingSecCik].some((value) =>
      value?.toLocaleLowerCase('de').includes(term),
    )
  })
})
const visibleEligible = computed(() => visible.value.filter((row) => row.availableModes.includes(mode.value)))
const visibleSelected = computed(() => visibleEligible.value.filter((row) => selected.value.has(row.id)).length)
const order = computed(() => eligible.value.filter((row) => selected.value.has(row.id)).map((row) => row.id))
const busy = computed(() => starting.value || run.value?.state === 'RUNNING')
const quota = computed(() => overview.value?.eodhd)
const cost = computed(() =>
  mode.value === 'SEC_REPORTS'
    ? 0
    : ((mode.value === 'PRICES' ? quota.value?.pricesCost : quota.value?.fundamentalsCost) ?? 0),
)
const estimate = computed(() => cost.value * order.value.length)
const insufficient = computed(() => cost.value > 0 && cost.value > (quota.value?.callsRemaining ?? 0))
const outcomes = computed(() => new Map(run.value?.outcomes.map((outcome) => [outcome.instrumentId, outcome])))
const runIds = computed(() => new Set(run.value?.instrumentIds))
const successCount = computed(() => run.value?.outcomes.filter((row) => row.state === 'SAVED').length ?? 0)
const failedCount = computed(() => run.value?.outcomes.filter((row) => row.state === 'FAILED').length ?? 0)
const currentName = computed(() => items.value.find((row) => row.id === run.value?.currentId)?.name)
const runAmount = computed(() => run.value?.outcomes.reduce((total, row) => total + row.saved, 0) ?? 0)

watch(mode, () => {
  selected.value = new Set()
})

function selectIds(ids: string[], checked: boolean) {
  const next = new Set(selected.value)
  for (const id of ids) {
    if (checked) next.add(id)
    else next.delete(id)
  }
  selected.value = next
}

async function load() {
  loading.value = true
  issue.value = ''
  try {
    const data = await api<Overview>(path, { signal: controller.signal })
    overview.value = data
    run.value = data.latest
    pollingIssue.value = ''
    schedulePoll()
  } catch (e) {
    if (!controller.signal.aborted) issue.value = apiError(e)
  } finally {
    loading.value = false
  }
}

function schedulePoll() {
  window.clearTimeout(timer)
  if (controller.signal.aborted || run.value?.state !== 'RUNNING') return
  timer = window.setTimeout(poll, 1800)
}

async function poll() {
  try {
    run.value = (await api<Run | null>(path + '/run', { signal: controller.signal })) ?? null
    pollingIssue.value = ''
    if (run.value?.state !== 'RUNNING') await load()
  } catch {
    if (!controller.signal.aborted)
      pollingIssue.value = 'Der Fortschritt ist gerade nicht erreichbar. Die Anzeige versucht es erneut.'
  } finally {
    schedulePoll()
  }
}

async function start(ids: string[]) {
  if (busy.value || !configured.value || !ids.length) return
  issue.value = ''
  starting.value = true
  try {
    run.value = await api<Run>(path + '/run', {
      method: 'POST',
      body: { mode: mode.value, instrumentIds: ids },
      signal: controller.signal,
    })
    schedulePoll()
  } catch (e) {
    if (controller.signal.aborted) return
    await load()
    issue.value = apiError(e)
  } finally {
    starting.value = false
  }
}

function resumeSelection() {
  if (!run.value) return
  const stopped = run.value
  mode.value = stopped.mode
  void nextTick(() => {
    selected.value = new Set(
      stopped.instrumentIds.filter(
        (id) => outcomes.value.get(id)?.state !== 'SAVED' && outcomes.value.get(id)?.state !== 'NO_DATA',
      ),
    )
  })
}

function reason(row: Instrument) {
  if (mode.value !== 'PRICES' && row.kind !== 'STOCK') return 'Berichte nur für Aktien'
  if (mode.value === 'SEC_REPORTS') return row.ambiguousSecCik ? 'Mehrere SEC-Zuordnungen' : 'SEC-Zuordnung fehlt'
  return 'EODHD-Symbol fehlt'
}

onMounted(load)
onBeforeUnmount(() => {
  controller.abort()
  window.clearTimeout(timer)
})
</script>

<template>
  <div class="grid gap-5">
    <header class="view-heading">
      <div>
        <h1>Datenabrufe</h1>
        <p>Letzte gespeicherte Kurse und Berichte ansehen und für ausgewählte Instrumente aktualisieren.</p>
      </div>
      <UButton
        icon="i-lucide-refresh-cw"
        variant="outline"
        color="neutral"
        :loading="loading"
        :disabled="busy"
        @click="load"
        >Datenstand aktualisieren</UButton
      >
    </header>

    <UAlert v-if="issue" color="error" variant="subtle" icon="i-lucide-circle-alert" :description="issue" />
    <p v-if="loading && !overview" class="surface empty-state" role="status">Datenstand wird geladen …</p>

    <template v-if="overview">
      <section v-if="run" class="surface run-panel" aria-label="Letzter Abruf">
        <div class="run-head">
          <div>
            <h2>
              {{
                run.state === 'RUNNING'
                  ? 'Abruf läuft'
                  : run.state === 'STOPPED'
                    ? 'Abruf gestoppt'
                    : 'Abruf abgeschlossen'
              }}
            </h2>
            <p class="text-muted">{{ modeLabel[run.mode] }} · {{ dateTime.format(new Date(run.startedAt)) }}</p>
          </div>
          <UButton
            v-if="run.state === 'STOPPED' || (run.state === 'FINISHED' && failedCount > 0)"
            type="button"
            variant="outline"
            color="neutral"
            @click="resumeSelection"
            >Offene und fehlgeschlagene auswählen</UButton
          >
        </div>
        <progress
          v-if="run.state === 'RUNNING'"
          class="progress"
          :value="run.outcomes.length"
          :max="run.instrumentIds.length"
          aria-label="Fortschritt des Datenabrufs"
        />
        <p role="status">
          {{ run.outcomes.length }} von {{ run.instrumentIds.length }} bearbeitet · {{ successCount }} mit Daten ·
          {{ failedCount }} fehlgeschlagen<span v-if="runAmount">
            · {{ runAmount }} {{ run.mode === 'PRICES' ? 'Kurse' : 'Berichte' }} gespeichert</span
          ><span v-if="run.waitingUntil">
            · Minutenlimit, wartet bis {{ dateTime.format(new Date(run.waitingUntil)) }}</span
          ><span v-else-if="currentName"> · aktuell {{ currentName }}</span>
        </p>
        <p v-if="run.stopReason || pollingIssue" role="alert" class="text-muted">
          {{ run.stopReason || pollingIssue }}
        </p>
      </section>

      <section class="surface data-panel" aria-label="Marktdaten je Instrument">
        <div class="panel-controls">
          <label
            >Abrufen
            <select v-model="mode" :disabled="busy || loading">
              <option v-for="(label, value) in modeLabel" :key="value" :value="value">{{ label }}</option>
            </select>
          </label>
          <label
            >Instrumente filtern
            <select v-model="filter">
              <option value="all">Alle Instrumente</option>
              <option value="cik">SEC-CIK prüfen ({{ items.filter((row) => row.pendingSecCik).length }})</option>
              <option value="eligible">Für diesen Abruf zugeordnet</option>
              <option value="missing">Ohne gespeicherten Kurs</option>
              <option value="stale">Letzter Kurs älter als 7 Tage</option>
            </select>
          </label>
          <label class="search-field"
            >Suche
            <input v-model="search" type="search" placeholder="Name, Symbol oder ISIN" />
          </label>
        </div>
        <div class="selection-bar">
          <div>
            <p>
              <strong>{{ order.length }} ausgewählt</strong> · {{ visible.length }} angezeigt ·
              {{ eligible.length }} abrufbar
            </p>
            <p v-if="cost && quota" class="text-muted">
              EODHD in Stockify: {{ quota.callsRemaining }} von {{ quota.dailyCalls }} API-Aufrufen übrig ·
              {{ quota.requestsPerMinute }} HTTP-Anfragen pro Minute
              <span v-if="estimate"> · Auswahl kostet {{ estimate }} API-Aufrufe</span>
            </p>
            <p v-if="cost && quota" class="text-muted">
              Tageskontingent erneuert sich {{ dateTime.format(new Date(quota.resetsAt)) }}.
            </p>
            <p v-if="!configured" class="text-muted">
              {{ mode === 'SEC_REPORTS' ? 'SEC-Kontakt-E-Mail' : 'EODHD-API-Token' }} im Backend hinterlegen.
            </p>
            <p v-else-if="cost && quota?.blockedUntil" class="text-muted">
              EODHD hat den Abruf bis {{ dateTime.format(new Date(quota.blockedUntil)) }} begrenzt.
            </p>
            <p v-else-if="insufficient" class="text-muted">
              Das Tageskontingent reicht für keinen weiteren Abruf dieser Art.
            </p>
            <p v-else-if="cost && quota && estimate > quota.callsRemaining" class="text-muted">
              Die Auswahl übersteigt das Tageskontingent. Der Abruf stoppt am Limit.
            </p>
            <p v-else-if="mode === 'SEC_REPORTS'" class="text-muted">
              Stockify verwendet die bisherige SEC-CIK oder sucht beim US-Ticker nach der CIK.
            </p>
            <p v-else-if="mode === 'EODHD_REPORTS'" class="text-muted">
              Der EODHD-Token benötigt Zugriff auf Fundamentaldaten.
            </p>
          </div>
          <UButton
            icon="i-lucide-download"
            :loading="starting"
            :disabled="busy || loading || !configured || insufficient || !order.length"
            @click="start(order)"
            >Auswahl abrufen</UButton
          >
        </div>
        <div
          v-if="visible.length"
          class="table-scroll"
          tabindex="0"
          role="region"
          aria-label="Datenstand pro Instrument"
        >
          <table class="data-table">
            <thead>
              <tr>
                <th scope="col" class="checkbox-cell">
                  <input
                    type="checkbox"
                    aria-label="Alle sichtbaren und abrufbaren Instrumente auswählen"
                    :checked="visibleEligible.length > 0 && visibleSelected === visibleEligible.length"
                    :indeterminate="visibleSelected > 0 && visibleSelected < visibleEligible.length"
                    :disabled="busy || !visibleEligible.length"
                    @change="
                      selectIds(
                        visibleEligible.map((row) => row.id),
                        ($event.target as HTMLInputElement).checked,
                      )
                    "
                  />
                </th>
                <th scope="col">Instrument</th>
                <th scope="col">Letzter gespeicherter Kurs</th>
                <th scope="col">EODHD-Anschluss</th>
                <th scope="col">Letzte Berichte</th>
                <th scope="col">Abruf</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in visible" :key="row.id">
                <td class="checkbox-cell">
                  <input
                    type="checkbox"
                    :aria-label="`${row.name} auswählen`"
                    :checked="selected.has(row.id)"
                    :disabled="busy || !row.availableModes.includes(mode)"
                    @change="selectIds([row.id], ($event.target as HTMLInputElement).checked)"
                  />
                </td>
                <th scope="row">
                  <NuxtLink :to="`/admin/katalog/${encodeURIComponent(row.id)}/bearbeiten`" class="instrument-link">{{
                    row.name
                  }}</NuxtLink>
                  <small>{{ row.symbol }} · {{ typeLabel[row.kind] ?? row.kind }}</small>
                  <small v-if="row.pendingSecCik">SEC-CIK {{ row.pendingSecCik }} prüfen</small>
                </th>
                <td>
                  <template v-if="row.latestQuote">
                    {{ longDate(row.latestQuote.date) }} ·
                    {{ money(Number(row.latestQuote.close), 2, row.latestQuote.currency) }}
                    <small>{{ row.latestQuote.source === 'MANUAL' ? 'Manuell' : row.latestQuote.source }}</small>
                  </template>
                  <span v-else class="text-muted">Kein Kurs</span>
                </td>
                <td>
                  <template v-if="row.providerSymbol">
                    {{ row.providerSymbol }} · {{ row.providerCurrency }}
                    <small
                      >{{ row.latestProviderQuote ? longDate(row.latestProviderQuote) : 'Kein Anbieterkurs' }} ·
                      {{ row.scheduled ? 'Mit Zeitplan' : 'Manuell' }}</small
                    >
                  </template>
                  <span v-else class="text-muted">Kein Symbol hinterlegt</span>
                </td>
                <td>
                  <template v-if="row.kind === 'STOCK'">
                    <small>Jahr {{ row.latestAnnualReport ? longDate(row.latestAnnualReport) : '–' }}</small>
                    <small v-if="row.lastReportImport"
                      >Letzter Import {{ longDate(row.lastReportImport.slice(0, 10)) }}</small
                    >
                    <small>Quartal {{ row.latestQuarterlyReport ? longDate(row.latestQuarterlyReport) : '–' }}</small>
                  </template>
                  <span v-else class="text-muted">–</span>
                </td>
                <td>
                  <small
                    v-if="outcomes.get(row.id)?.state === 'SAVED' && !outcomes.get(row.id)?.saved"
                    class="result-positive"
                    >Bereits aktuell</small
                  >
                  <small v-else-if="outcomes.get(row.id)?.state === 'SAVED'" class="result-positive"
                    >{{ outcomes.get(row.id)?.saved }}
                    {{ run?.mode === 'PRICES' ? 'Kurse' : 'Berichte' }} gespeichert</small
                  >
                  <small v-else-if="outcomes.get(row.id)?.state === 'FAILED'" class="text-error">{{
                    outcomes.get(row.id)?.message
                  }}</small>
                  <small v-else-if="outcomes.get(row.id)">Keine Daten vom Anbieter</small>
                  <small v-else-if="run?.currentId === row.id">Abruf läuft …</small>
                  <small v-else-if="runIds.has(row.id)">{{
                    run?.state === 'RUNNING' ? 'Ausstehend' : 'Ausgelassen'
                  }}</small>
                  <UButton
                    v-if="row.availableModes.includes(mode)"
                    type="button"
                    size="xs"
                    variant="ghost"
                    :disabled="busy || loading || !configured || insufficient"
                    :aria-label="`${modeLabel[mode]} für ${row.name} abrufen`"
                    @click="start([row.id])"
                    >Abrufen</UButton
                  >
                  <small v-else>{{ reason(row) }}</small>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="empty-state">
          {{ items.length ? 'Keine passenden Instrumente.' : 'Der Instrumentenkatalog ist leer.' }}
        </p>
      </section>
    </template>
  </div>
</template>

<style scoped>
.view-heading p {
  color: var(--muted);
  margin-top: 0.35rem;
}
.data-panel {
  overflow: hidden;
}
.panel-controls,
.selection-bar,
.run-head {
  display: flex;
  flex-wrap: wrap;
  align-items: end;
  gap: 0.75rem 1rem;
}
.panel-controls,
.selection-bar,
.run-panel {
  padding: 0.95rem 1rem;
}
.panel-controls {
  align-items: stretch;
}
.panel-controls label {
  display: grid;
  align-content: end;
  gap: 0.3rem;
  font-size: 0.85rem;
}
.panel-controls select,
.panel-controls input {
  border: 1px solid var(--line);
  border-radius: 0.5rem;
  width: 100%;
  padding: 0.45rem 0.6rem;
}
.search-field {
  flex: 1;
  min-width: 13rem;
}
.selection-bar {
  align-items: center;
  justify-content: space-between;
  border-top: 1px solid var(--line);
  font-size: 0.875rem;
}
.run-panel {
  display: grid;
  gap: 0.5rem;
  font-size: 0.875rem;
}
.run-head {
  justify-content: space-between;
}
h2 {
  font-size: 1rem;
  font-weight: 650;
}
.progress {
  width: 100%;
  height: 0.6rem;
  accent-color: var(--primary);
}
.table-scroll {
  overflow: auto;
}
.data-table th {
  text-align: left;
}
.data-table small {
  display: block;
  color: var(--muted);
  font-weight: 400;
}
.data-table small.text-error {
  color: var(--ui-error);
}
.data-table small.result-positive {
  color: #09785b;
}
.instrument-link {
  font-weight: 650;
}
.instrument-link:hover {
  text-decoration: underline;
}
.checkbox-cell {
  width: 2rem;
}
.checkbox-cell input {
  accent-color: var(--primary);
}
</style>
