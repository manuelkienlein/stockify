<script setup lang="ts">
import SyncHistory from '~/features/catalog/components/SyncHistory.vue'
import { sourceLabel, syncSource } from '~/features/catalog/utils/sync-source'
import { datasets, instrumentKey } from '~/features/catalog/utils/market-selection'
import { useMarketCatalog } from '~/features/catalog/composables/useMarketCatalog'
import { selectedInstruments } from '~/features/catalog/utils/sync-selection'
import { catalogProgress, syncProgress } from '~/features/catalog/utils/sync-progress'
import { pagePaths } from '~/shared/utils/page-paths'
import { catalogClient } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { longDate, money } from '~/shared/utils/format'
import type {
  MarketDataSelection,
  Mode,
  MarketData as Instrument,
  BatchRun as Run,
  Overview,
  PullStatus,
} from '~/shared/api/generated/stockify'

const modeLabel: Record<Mode, string> = {
  PRICES: 'Tageskurse und Splits',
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
const { refreshBackend } = usePortfolio()
const controller = new AbortController()
const overview = shallowRef<Overview>()
const statusRevision = ref(0)
const run = shallowRef<Run | null>(null)
const refresh = ref<'manual' | 'background' | null>('manual')
const toast = useToast()
const starting = ref<'catalog' | 'selection' | 'filtered' | 'row' | null>(null)
const startingRow = ref<string>()
const tab = ref(useRoute().query.tab === 'market-data' ? 'market-data' : 'local')
const showRemote = computed(() => !!remote.value && tab.value === 'market-data')
const tabs = computed(() => [
  { value: 'local', label: 'Lokaler Katalog', icon: 'i-lucide-library' },
  { value: 'market-data', label: 'Market Data', icon: 'i-lucide-cloud-download', disabled: !remote.value },
])
const mode = ref<Mode>('PRICES')
const search = ref('')
const filter = ref('all')
const issue = ref('')
const pollingIssue = ref('')
const selected = shallowRef(new Set<string>())
let timer: number | undefined

useSeoMeta({ title: 'Datenabrufe | Stockify' })

const remote = computed(() => overview.value?.marketData)
const market = reactive(useMarketCatalog(acceptPull, () => load(true)))
const savingDirect = ref(false)
const nextAt = computed(() => (remote.value ? remote.value.nextScheduledAt : overview.value?.nextPriceAt))
const direct = ref(false)
const source = computed(() => syncSource(!!remote.value, direct.value))
const viaService = computed(() => source.value === 'MARKET_DATA')
const items = computed(() =>
  (overview.value?.instruments ?? []).map(({ instrument, availableModes, directModes }) => ({
    ...instrument,
    remoteRow: market.instruments.get(instrumentKey(instrument)),
    automatic: remote.value ? market.active.has(instrumentKey(instrument)) : instrument.scheduled,
    availableModes: viaService.value ? availableModes : directModes,
  })),
)
const automaticLabel = computed(() => {
  if (!remote.value) {
    if (!overview.value?.eodhdConfigured) return 'Kein EODHD-Token hinterlegt'
    return 'EODHD · ' + items.value.filter((row) => row.scheduled).length + ' automatisch'
  }
  if (!market.data) return market.loading ? 'Market Data wird geladen …' : 'Automatische Auswahl nicht verfügbar'
  const { all, dataset } = market.data.subscription
  const scope = all ? 'Alle automatisch' : market.active.size + ' automatisch'
  return 'Market Data · ' + scope + (dataset === 'ALL' ? '' : ' · ' + datasets[dataset])
})
const eligible = computed(() => items.value.filter((row) => row.availableModes.includes(mode.value)))
const configured = computed(
  () =>
    viaService.value ||
    (mode.value === 'SEC_REPORTS' ? overview.value?.secConfigured : overview.value?.eodhdConfigured),
)
const visible = computed(() => {
  const term = search.value.trim().toLocaleLowerCase('de')
  const staleDate = new Date(Date.now() - 7 * 86400_000).toISOString().slice(0, 10)
  return items.value.filter((row) => {
    if (filter.value === 'automatic' && !row.automatic) return false
    if (filter.value === 'eligible' && !row.availableModes.includes(mode.value)) return false
    if (filter.value === 'unavailable' && row.availableModes.includes(mode.value)) return false
    if (filter.value === 'annual' && (row.kind !== 'STOCK' || row.latestAnnualReport)) return false
    if (filter.value === 'quarterly' && (row.kind !== 'STOCK' || row.latestQuarterlyReport)) return false
    if (filter.value === 'missing' && row.latestQuote) return false
    if (filter.value === 'stale' && (!row.latestQuote || row.latestQuote.date >= staleDate)) return false
    return [row.name, row.symbol, row.isin, row.providerSymbol, row.secCik].some((value) =>
      value?.toLocaleLowerCase('de').includes(term),
    )
  })
})
const visibleEligible = computed(() => visible.value.filter((row) => row.availableModes.includes(mode.value)))
const scope = computed(() => selectedInstruments(eligible.value, visibleEligible.value, selected.value))
const order = computed(() => scope.value.all)
const visibleOrder = computed(() => scope.value.visible)
const visibleSelected = computed(() => visibleOrder.value.length)
const pulling = computed(() => remote.value?.state === 'QUEUED' || remote.value?.state === 'RUNNING')
const busy = computed(
  () =>
    savingDirect.value ||
    market.saving ||
    refresh.value !== null ||
    starting.value !== null ||
    pulling.value ||
    run.value?.state === 'RUNNING',
)
const activeRow = computed(() => {
  if (startingRow.value) return startingRow.value
  const job = run.value
  return job?.state === 'RUNNING' &&
    job.mode === mode.value &&
    job.source === source.value &&
    job.instrumentIds.length === 1
    ? job.currentId
    : null
})
const quota = computed(() => overview.value?.eodhd)
const cost = computed(() =>
  viaService.value || mode.value === 'SEC_REPORTS'
    ? 0
    : ((mode.value === 'PRICES' ? quota.value?.pricesCost : quota.value?.fundamentalsCost) ?? 0),
)
const securities = computed(() => new Set(items.value.filter((row) => row.kind !== 'CRYPTO').map((row) => row.id)))
function creditCost(ids: string[]) {
  // For securities the direct provider charges one more request for split history.
  const splits = !viaService.value && mode.value === 'PRICES' ? ids.filter((id) => securities.value.has(id)).length : 0
  return cost.value * ids.length + splits
}
const estimate = computed(() => creditCost(order.value))
const insufficient = computed(() => cost.value > 0 && cost.value > (quota.value?.callsRemaining ?? 0))
const outcomes = computed(() => new Map(run.value?.outcomes.map((outcome) => [outcome.instrumentId, outcome])))
const matchesRun = computed(() => run.value?.mode === mode.value && run.value.source === source.value)
const rowResults = computed(() => (matchesRun.value ? outcomes.value : undefined))
function resultDate(id: string) {
  const date = rowResults.value?.get(id)?.latestPriceDate
  return date ? longDate(date) : ''
}
const runIds = computed(() => new Set(matchesRun.value ? run.value?.instrumentIds : []))
const progress = computed(() => run.value && syncProgress(run.value))
const currentName = computed(() => items.value.find((row) => row.id === run.value?.currentId)?.name)

watch(remote, (current, previous) => {
  if (!current) return
  if (!previous) return
  if (!['QUEUED', 'RUNNING'].includes(previous.state)) return
  if (current.state === 'SUCCEEDED' || current.state === 'FAILED') {
    if (current.state === 'SUCCEEDED') void refreshBackend()
    toast.add({ title: catalogProgress(current), color: current.state === 'FAILED' ? 'error' : 'success' })
  }
})

watch(run, (current, previous) => {
  if (previous?.state !== 'RUNNING' || !current || current.id !== previous.id || current.state === 'RUNNING') return
  if (current.mode === 'PRICES') void refreshBackend()
  const counts = syncProgress(current)
  const failed = current.state === 'STOPPED' || counts.failed > 0
  const latest = current.instrumentIds.length === 1 ? current.outcomes[0]?.latestPriceDate : null
  toast.add({
    title: failed ? 'Abruf mit Fehlern beendet' : 'Abruf abgeschlossen · ' + sourceLabel(current.source, current.mode),
    description:
      latest && !failed
        ? (counts.saved ? 'Daten gespeichert' : 'Keine Änderung') +
          ' · Letzter gelieferter Kurs vom ' +
          longDate(latest)
        : `${counts.saved} aktualisiert · ${counts.current} unverändert · ${counts.empty} ohne Daten · ${counts.failed} fehlgeschlagen`,
    color: failed ? 'error' : counts.empty ? 'warning' : 'success',
  })
})

watch(
  mode,
  () => {
    direct.value = false
  },
  { flush: 'sync' },
)
watch([mode, source], () => {
  filter.value = 'all'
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

async function load(silent = false) {
  window.clearTimeout(timer)
  refresh.value = silent ? 'background' : 'manual'
  issue.value = ''
  try {
    const data = await api('getMarketDataOverview', { signal: controller.signal })
    if (!overview.value && data.latest?.state === 'RUNNING') {
      mode.value = data.latest.mode
    }
    if (!data.marketData) tab.value = 'local'
    overview.value = data
    statusRevision.value++
    if (data.marketData) void market.load()
    run.value = data.latest
    pollingIssue.value = ''
    schedulePoll()
  } catch (e) {
    if (controller.signal.aborted) return
    issue.value = apiError(e)
    if (silent && overview.value) timer = window.setTimeout(() => load(true), 30_000)
  } finally {
    refresh.value = null
  }
}

function schedulePoll() {
  window.clearTimeout(timer)
  if (controller.signal.aborted) return
  if (pulling.value || run.value?.state === 'RUNNING') {
    timer = window.setTimeout(poll, 1800)
  } else if (nextAt.value) {
    const delay = Date.parse(nextAt.value) - Date.now() + 2000
    timer = window.setTimeout(() => load(true), Math.max(5000, Math.min(delay, 2_147_483_647)))
  }
}

async function poll() {
  try {
    if (pulling.value && overview.value) {
      const marketData = await api('getMarketDataPull', { signal: controller.signal })
      overview.value = { ...overview.value, marketData }
      pollingIssue.value = ''
      if (!pulling.value) return load(true)
    }
    if (run.value?.state === 'RUNNING') {
      run.value = await api('getMarketDataRun', { path: { runId: run.value.id }, signal: controller.signal })
      pollingIssue.value = ''
      if (run.value.state !== 'RUNNING') return load(true)
    }
  } catch (e) {
    if ((e as { status?: number })?.status === 404 && !controller.signal.aborted) {
      run.value = null
      return load(true)
    }
    if (!controller.signal.aborted)
      pollingIssue.value = 'Der Fortschritt ist gerade nicht erreichbar. Die Anzeige versucht es erneut.'
  }
  schedulePoll()
}

async function pullMarketData(scope: MarketDataSelection, full: boolean) {
  if (busy.value || !overview.value?.marketData) return
  window.clearTimeout(timer)
  starting.value = 'catalog'
  issue.value = ''
  try {
    const marketData =
      scope.all && scope.dataset === 'ALL'
        ? await api('pullMarketData', { query: { full }, signal: controller.signal })
        : await api('pullMarketSelection', { body: scope, signal: controller.signal })
    acceptPull(marketData)
  } catch (e) {
    if (controller.signal.aborted) return
    await load(true)
    issue.value = apiError(e)
  } finally {
    starting.value = null
  }
}

function acceptPull(marketData: PullStatus) {
  if (!overview.value) return
  overview.value = { ...overview.value, marketData }
  schedulePoll()
}

type LocalRow = (typeof items.value)[number]
function unavailable(row: LocalRow) {
  if (remote.value) {
    if (market.issue) return 'Market Data ist nicht erreichbar'
    if (market.loading && !market.data) return 'Katalog wird geladen'
    if (row.automatic) return
    return row.remoteRow ? row.remoteRow.disabled : 'Bei Market Data nicht verfügbar'
  }
  if (!row.providerSymbol) return 'Zuerst EODHD-Symbol und Kurswährung hinterlegen'
  if (!overview.value?.eodhdConfigured && !row.scheduled) return 'EODHD-Token fehlt'
}

async function toggleAutomatic(row: LocalRow) {
  if (busy.value || unavailable(row)) return
  if (remote.value) {
    // A selected instrument can disappear from the service. It must still be possible to stop it.
    const entry = row.remoteRow ?? { category: 'instruments', name: row.name, detail: '', key: instrumentKey(row) }
    await market.change([entry], !row.automatic)
    return
  }
  if (
    !row.scheduled &&
    !window.confirm(
      'Regelmäßig Kurse für „' +
        row.name +
        '“ über EODHD laden? Kurse und ggf. aktivierte Jahresberichte verbrauchen eigene Credits.',
    )
  )
    return
  savingDirect.value = true
  try {
    await api('setEodhdSchedule', {
      body: { instrumentId: row.id, enabled: !row.scheduled },
      signal: controller.signal,
    })
    await load(true)
  } catch (e) {
    if (!controller.signal.aborted) toast.add({ title: apiError(e), color: 'error' })
  } finally {
    savingDirect.value = false
  }
}

function calls(n: number) {
  return `${n} ${n === 1 ? 'Credit' : 'Credits'}`
}
async function start(ids: string[], origin: 'row' | 'selection' | 'filtered') {
  if (busy.value || insufficient.value || !configured.value || !ids.length) return
  const hidden = ids.filter((id) => !scope.value.visibleIds.has(id)).length
  const total = creditCost(ids)
  const available = quota.value?.callsRemaining ?? 0
  if (hidden || total > available || (total && origin === 'filtered' && !order.value.length)) {
    const parts = [`${ids.length} ${ids.length === 1 ? 'Instrument' : 'Instrumente'} abrufen?`]
    if (hidden) parts.push(`${hidden} davon außerhalb des Filters.`)
    if (total) parts.push(`Bedarf: ${calls(total)}. Verfügbar: ${available}.`)
    if (total > available) parts.push('Der Abruf stoppt am Tageslimit.')
    if (!window.confirm(parts.join(' '))) return
  }
  issue.value = ''
  window.clearTimeout(timer)
  starting.value = origin
  startingRow.value = origin === 'row' ? ids[0] : undefined
  try {
    run.value = await api('createMarketDataRun', {
      body: { mode: mode.value, instrumentIds: ids, source: source.value },
      signal: controller.signal,
    })
    if (run.value.state === 'RUNNING') schedulePoll()
    else await load(true)
  } catch (e) {
    if (controller.signal.aborted) return
    await load(true)
    issue.value = apiError(e)
  } finally {
    starting.value = null
    startingRow.value = undefined
  }
}

function resumeSelection() {
  if (!run.value) return
  const stopped = run.value
  mode.value = stopped.mode
  direct.value = !!remote.value && stopped.source === 'DIRECT'
  void nextTick(() => {
    selected.value = new Set(
      stopped.instrumentIds.filter(
        (id) => outcomes.value.get(id)?.state !== 'SAVED' && outcomes.value.get(id)?.state !== 'NO_DATA',
      ),
    )
  })
}

function reason(row: Instrument) {
  if (viaService.value && !row.isin && row.kind !== 'CRYPTO') return 'ISIN fehlt'
  if (mode.value !== 'PRICES' && row.kind !== 'STOCK') return 'Berichte nur für Aktien'
  if (mode.value === 'SEC_REPORTS') return row.ambiguousSecCik ? 'Mehrere SEC-Zuordnungen' : 'SEC-Zuordnung fehlt'
  return 'EODHD-Symbol fehlt'
}

onMounted(() => load())
onBeforeUnmount(() => {
  controller.abort()
  window.clearTimeout(timer)
})
</script>

<template>
  <div class="grid min-w-0 gap-4">
    <header class="view-heading mb-0!">
      <div>
        <h1>Datenabrufe</h1>
        <p>Aktualisiere lokale Instrumente oder übernimm Daten aus Market Data.</p>
      </div>
      <UTooltip text="Ansicht aktualisieren">
        <UButton
          icon="i-lucide-refresh-cw"
          variant="outline"
          color="neutral"
          aria-label="Ansicht aktualisieren"
          :loading="refresh === 'manual'"
          :disabled="busy"
          @click="load()"
        />
      </UTooltip>
    </header>

    <UAlert v-if="issue" color="error" variant="subtle" icon="i-lucide-circle-alert" :description="issue" />
    <p v-if="pollingIssue" role="alert" class="text-muted">{{ pollingIssue }}</p>
    <p v-if="refresh && !overview" class="surface empty-state" role="status">Datenstand wird geladen …</p>

    <template v-if="overview">
      <div class="flex flex-wrap gap-3 items-center">
        <UTabs v-model="tab" :items="tabs" :content="false" :unmount-on-hide="false" class="max-w-full" />
        <span v-if="!remote" class="text-sm text-muted">Market Data ist nicht verbunden.</span>
        <UButton v-else-if="!showRemote && pulling" size="sm" variant="link" @click="tab = 'market-data'">{{
          catalogProgress(remote)
        }}</UButton>
        <div
          v-if="remote || overview.eodhdConfigured"
          class="inline-flex items-center gap-x-2 gap-y-1 flex-wrap text-sm text-muted md:ml-auto"
          role="status"
        >
          <UIcon name="i-lucide-calendar-clock" class="size-4" />
          <span>{{ automaticLabel }}</span>
          <span v-if="!nextAt">· Zeitplan deaktiviert</span>
          <span
            v-else-if="
              remote ? market.active.size || market.data?.subscription.all : items.some((row) => row.scheduled)
            "
            >· Nächster Abruf am {{ dateTime.format(new Date(nextAt)) }}</span
          >
        </div>
      </div>
      <UAlert
        v-if="remote && market.issue"
        color="error"
        variant="subtle"
        :description="market.issue"
        :actions="[{ label: 'Erneut laden', onClick: market.load }]"
      />
      <MarketDataCatalog
        v-if="showRemote && remote"
        :busy="busy || market.loading || !!market.issue"
        :data="market.data"
        :rows="market.rows"
        :active="market.active"
        :remote="remote"
        :revision="statusRevision"
        @change="market.change"
        @reload="market.load"
        @pull="pullMarketData"
      >
        <section
          v-if="remote && remote.state !== 'IDLE'"
          class="flex flex-wrap gap-x-3 gap-y-2 items-center text-sm"
          aria-label="Market-Data-Abgleich"
        >
          <h2 class="font-semibold">
            Letzter Abgleich
            <span v-if="remote.finishedAt" class="font-normal text-muted">
              · {{ dateTime.format(new Date(remote.finishedAt)) }}</span
            >
          </h2>
          <ol v-if="pulling" class="catalog-steps" aria-label="Fortschritt der Katalogsynchronisierung">
            <li
              :aria-current="remote.state === 'QUEUED' ? 'step' : undefined"
              :class="{ complete: remote.state === 'RUNNING' }"
            >
              Vorgemerkt
            </li>
            <li
              :aria-current="remote.stage === 'DOWNLOADING' ? 'step' : undefined"
              :class="{ complete: remote.stage === 'IMPORTING' }"
            >
              Download
            </li>
            <li :aria-current="remote.stage === 'IMPORTING' ? 'step' : undefined">Import</li>
          </ol>
          <p role="status" :class="{ 'text-error': remote.state === 'FAILED' }">
            {{ starting === 'catalog' ? 'Abgleich wird gestartet …' : catalogProgress(remote) }}
            <span v-if="pulling">
              · {{ remote.full ? 'Gesamte Historie' : 'Änderungen seit dem letzten Abgleich' }}</span
            >
          </p>
          <PendingImports v-if="remote.state === 'SUCCEEDED'" notice />
          <p v-if="remote.error" role="alert" class="text-error">{{ remote.error }}</p>
        </section>
      </MarketDataCatalog>
      <section v-if="!showRemote && run && progress" class="surface run-panel" aria-label="Letzter Instrumentenabruf">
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
            <p class="text-muted">
              {{ sourceLabel(run.source, run.mode) }} · {{ modeLabel[run.mode] }} ·
              {{ dateTime.format(new Date(run.startedAt)) }}
            </p>
          </div>
          <UButton
            v-if="run.state === 'STOPPED' || (run.state === 'FINISHED' && progress.failed > 0)"
            :disabled="busy"
            type="button"
            variant="outline"
            color="neutral"
            @click="resumeSelection"
            >Offene und fehlgeschlagene auswählen</UButton
          >
        </div>
        <progress
          v-if="run.state === 'RUNNING' && run.instrumentIds.length > 1"
          class="progress"
          :value="run.outcomes.length"
          :max="run.instrumentIds.length"
          aria-label="Fortschritt des Datenabrufs"
        />
        <p role="status">
          {{ run.outcomes.length }} von {{ run.instrumentIds.length }} bearbeitet · {{ progress.saved }} aktualisiert ·
          {{ progress.current }} unverändert · {{ progress.empty }} ohne Daten · {{ progress.failed }} fehlgeschlagen
          <span v-if="run.instrumentIds.length > run.outcomes.length">
            · {{ run.instrumentIds.length - run.outcomes.length }} offen</span
          >
          <span v-if="progress.records">
            · {{ progress.records }} {{ run.mode === 'PRICES' ? 'Datensätze' : 'Berichte' }} gespeichert</span
          ><span v-if="run.waitingUntil">
            · Minutenlimit, wartet bis {{ dateTime.format(new Date(run.waitingUntil)) }}</span
          ><span v-else-if="currentName"> · aktuell {{ currentName }}</span>
        </p>
        <p v-if="run.stopReason" role="alert" class="text-error">
          {{ run.stopReason }}
        </p>
      </section>

      <SyncHistory v-if="!showRemote && run" :latest="run" :labels="modeLabel" />

      <section v-if="!showRemote" class="surface data-panel" aria-label="Marktdaten je Instrument">
        <h2 class="px-4 pt-4">Instrumente aktualisieren</h2>
        <div class="panel-controls">
          <label
            >Datenart
            <select v-model="mode" :disabled="busy">
              <option v-for="(label, value) in modeLabel" :key="value" :value="value">{{ label }}</option>
            </select>
          </label>
          <label v-if="remote"
            >Quelle für manuelle Abrufe
            <select v-model="direct" :disabled="busy">
              <option :value="false">Market Data (Standard)</option>
              <option :value="true">{{ sourceLabel('DIRECT', mode) }}</option>
            </select>
          </label>
          <label
            >Instrumente filtern
            <select v-model="filter">
              <option value="all">Alle Instrumente</option>
              <option v-if="remote || overview.eodhdConfigured" value="automatic">
                {{ remote ? 'Automatisch über Market Data' : 'Automatisch über EODHD' }}
              </option>
              <option value="eligible">Abrufbar</option>
              <option value="unavailable">Nicht abrufbar</option>
              <template v-if="mode === 'PRICES'"
                ><option value="missing">Ohne gespeicherten Kurs</option>
                <option value="stale">Letzter Kurs älter als 7 Tage</option></template
              >
              <template v-else
                ><option value="annual">Aktien ohne Jahresbericht</option>
                <option v-if="mode === 'SEC_REPORTS'" value="quarterly">Aktien ohne Quartalsbericht</option></template
              >
            </select>
          </label>
          <label class="search-field"
            >Suche
            <input v-model="search" type="search" placeholder="Name, Symbol, ISIN oder CIK" />
          </label>
        </div>
        <div class="selection-bar">
          <div>
            <p v-if="order.length" role="status">
              <strong>{{ order.length }} ausgewählt</strong> · {{ visibleSelected }} im Filter
              <strong v-if="order.length > visibleSelected" class="text-amber-800">
                · {{ order.length - visibleSelected }} außerhalb des Filters</strong
              >
            </p>
            <p class="text-muted">{{ visible.length }} angezeigt · {{ visibleEligible.length }} davon abrufbar</p>
            <p v-if="cost && quota" class="text-muted">
              EODHD in Stockify: {{ quota.callsRemaining }} von {{ quota.dailyCalls }} Credits übrig ·
              {{ quota.requestsPerMinute }} HTTP-Anfragen pro Minute
              <span v-if="estimate"> · Auswahl benötigt {{ calls(estimate) }}</span>
            </p>
            <p v-if="cost && quota" class="text-muted">
              Tageskontingent erneuert sich {{ dateTime.format(new Date(quota.resetsAt)) }}.
            </p>
            <p v-if="!configured" class="text-muted">
              {{ mode === 'SEC_REPORTS' ? 'Kontakt-E-Mail in STOCKIFY_MARKET_SEC_CONTACT' : 'EODHD-API-Token' }} in Core
              hinterlegen.
            </p>
            <p v-else-if="cost && quota?.blockedUntil" class="text-muted">
              EODHD hat den Abruf bis {{ dateTime.format(new Date(quota.blockedUntil)) }} begrenzt.
            </p>
            <p v-else-if="insufficient" class="text-muted">
              Das Tageskontingent reicht für keinen weiteren Abruf dieser Art.
            </p>
            <p v-else-if="cost && quota && estimate > quota.callsRemaining" class="text-muted">
              Das Kontingent reicht für einen Teil der Auswahl. Der Abruf stoppt am Limit.
            </p>
            <p v-else-if="!viaService && mode === 'SEC_REPORTS'" class="text-muted">
              Stockify verwendet die bisherige SEC-CIK oder sucht beim US-Ticker nach der CIK.
            </p>
            <p v-else-if="!viaService && mode === 'EODHD_REPORTS'" class="text-muted">
              Der EODHD-Token benötigt Zugriff auf Fundamentaldaten.
            </p>
          </div>
          <div class="flex flex-wrap items-center justify-end gap-2">
            <UButton
              v-if="!order.length"
              icon="i-lucide-download"
              :disabled="busy || !configured || insufficient || !visibleEligible.length"
              :loading="starting === 'filtered'"
              @click="
                start(
                  visibleEligible.map((row) => row.id),
                  'filtered',
                )
              "
              >{{ search || filter !== 'all' ? 'Alle im Filter abrufen' : 'Alle abrufen' }} ({{
                visibleEligible.length
              }})</UButton
            >
            <UButton
              v-if="order.length"
              color="neutral"
              variant="ghost"
              :disabled="busy"
              @click="selected = new Set<string>()"
              >Auswahl löschen</UButton
            >
            <UButton
              v-if="order.length > visibleSelected && visibleSelected"
              :disabled="busy || !configured || insufficient"
              :loading="starting === 'filtered'"
              @click="start(visibleOrder, 'filtered')"
            >
              Nur {{ visibleSelected }} im Filter abrufen{{
                cost ? ' · ' + calls(creditCost(visibleOrder)) : ''
              }}</UButton
            >
            <UButton
              v-if="order.length"
              icon="i-lucide-download"
              :variant="order.length > visibleSelected ? 'outline' : 'solid'"
              :loading="starting === 'selection'"
              :disabled="busy || !configured || insufficient"
              @click="start(order, 'selection')"
              >{{ order.length }} {{ order.length === 1 ? 'Instrument' : 'Instrumente' }} abrufen</UButton
            >
          </div>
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
                <th
                  v-if="remote || overview.eodhdConfigured"
                  class="sync-cell"
                  scope="col"
                  aria-label="Automatische Synchronisierung"
                >
                  Sync
                </th>
                <th scope="col">Instrument</th>
                <th scope="col">Letzter Kurs</th>
                <th scope="col">
                  {{ viaService ? 'Zuordnung' : mode === 'SEC_REPORTS' ? 'SEC-Zuordnung' : 'EODHD-Anschluss' }}
                </th>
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
                <td v-if="remote || overview.eodhdConfigured" class="sync-cell">
                  <MarketDataSyncButton
                    :name="row.name"
                    :active="row.automatic"
                    :direct="!remote"
                    :disabled="busy || market.loading"
                    :unavailable="unavailable(row)"
                    :paused="!nextAt"
                    local
                    @toggle="toggleAutomatic(row)"
                  />
                </td>
                <th scope="row">
                  <NuxtLink :to="pagePaths.editInstrument(row.id)" class="instrument-link">{{ row.name }}</NuxtLink>
                  <small
                    >{{ row.symbol }} · {{ typeLabel[row.kind] ?? row.kind
                    }}<span v-if="row.automatic && (remote || overview.eodhdConfigured)" class="text-primary">
                      · {{ remote ? 'Market Data' : 'EODHD' }}</span
                    ></small
                  >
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
                  <template v-if="viaService">
                    {{ row.isin || (row.kind === 'CRYPTO' ? row.symbol : 'ISIN fehlt') }}
                    <small v-if="row.kind === 'CRYPTO' && !row.isin">Kryptokürzel</small>
                  </template>
                  <template v-else-if="mode === 'SEC_REPORTS'">
                    {{
                      row.availableModes.includes(mode)
                        ? row.secCik
                          ? 'CIK ' + row.secCik
                          : 'Suche per US-Ticker'
                        : reason(row)
                    }}
                  </template>
                  <template v-else-if="row.providerSymbol">
                    {{ row.providerSymbol }} · {{ row.providerCurrency }}
                    <small
                      >{{ row.latestProviderQuote ? longDate(row.latestProviderQuote) : 'Kein Anbieterkurs' }} ·
                      {{ row.scheduled && !remote && nextAt ? 'Mit Zeitplan' : 'Manuell' }}</small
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
                    v-if="rowResults?.get(row.id)?.state === 'SAVED' && !rowResults.get(row.id)?.saved"
                    class="text-muted"
                    >Keine Änderung</small
                  >
                  <small v-else-if="rowResults?.get(row.id)?.state === 'SAVED'" class="result-positive"
                    >{{ rowResults.get(row.id)?.saved }}
                    {{
                      run?.mode === 'PRICES'
                        ? rowResults.get(row.id)?.saved === 1
                          ? 'Datensatz'
                          : 'Datensätze'
                        : rowResults.get(row.id)?.saved === 1
                          ? 'Bericht'
                          : 'Berichte'
                    }}
                    gespeichert</small
                  >
                  <small v-else-if="rowResults?.get(row.id)?.state === 'FAILED'" class="text-error">{{
                    rowResults.get(row.id)?.message
                  }}</small>
                  <small v-else-if="rowResults?.get(row.id)">{{
                    viaService ? 'Keine passenden Daten in Market Data' : 'Keine Daten vom Anbieter'
                  }}</small>
                  <small v-else-if="matchesRun && run?.currentId === row.id">Abruf läuft …</small>
                  <small v-else-if="runIds.has(row.id)">{{
                    run?.state === 'RUNNING' ? 'Ausstehend' : 'Ausgelassen'
                  }}</small>
                  <small v-if="rowResults?.get(row.id)?.latestPriceDate">
                    Letzter gelieferter Kurs {{ resultDate(row.id) }}
                  </small>
                  <small
                    v-else-if="
                      mode === 'PRICES' && rowResults?.get(row.id)?.state === 'SAVED' && rowResults.get(row.id)?.saved
                    "
                  >
                    Kein Kurs geliefert
                  </small>
                  <UButton
                    v-if="row.availableModes.includes(mode)"
                    type="button"
                    size="xs"
                    variant="ghost"
                    :disabled="busy || !configured || insufficient"
                    :aria-label="`${modeLabel[mode]} für ${row.name} über ${sourceLabel(source, mode)} abrufen`"
                    :loading="activeRow === row.id"
                    @click="start([row.id], 'row')"
                    >Abrufen · {{ sourceLabel(source, mode)
                    }}{{ cost ? ' · ' + calls(creditCost([row.id])) : '' }}</UButton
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
.catalog-steps {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 0.5rem;
  font-size: 0.8rem;
  color: var(--muted);
}
.catalog-steps li {
  border-top: 4px solid var(--line);
  padding-top: 0.3rem;
}
.catalog-steps .complete,
.catalog-steps [aria-current] {
  border-color: var(--ui-primary);
}
.catalog-steps [aria-current] {
  color: var(--ui-text-highlighted);
  font-weight: 650;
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
.data-table .sync-cell {
  width: 2.5rem;
  padding-inline: 0.25rem;
  text-align: center;
}
.checkbox-cell {
  width: 2rem;
}
.checkbox-cell input {
  accent-color: var(--primary);
}
</style>
