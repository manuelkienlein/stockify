<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { companyMetrics, financialValue, type CompanyMetric } from '~/features/research/utils/company-metrics'
import { choices } from '~/features/catalog/utils/catalog-options'
import { fetchFinancialSeries, type FinancialPeriod } from '~/features/research/api/research-backend'
import type { Status } from '~/shared/api/generated/stockify'

const props = defineProps<{
  syncStatus?: Status
  mappingChanged: boolean
  id: string
  instrumentCurrency: string
  currencies: string[]
  issuerCik?: string | null
}>()
const apiBase = useApiBase()
const api = catalogClient(apiBase)
const issue = ref('')
const saved = ref('')
const busy = ref(false)
const dirty = ref(false)
const published = ref('')
const year = ref(new Date().getFullYear())
const periodEnds = { FY: '12-31', Q1: '03-31', Q2: '06-30', Q3: '09-30', Q4: '12-31' } as const
const period = ref<keyof typeof periodEnds>('FY')
const currency = ref(props.instrumentCurrency)
const reportsBusy = ref(false)
const reportsError = ref('')
const reports = ref<FinancialPeriod[]>([])
const knownCik = computed(() => {
  if (props.issuerCik) return props.issuerCik
  const identifiers = new Set(
    reports.value.filter((row) => /^SEC\.\d{10}$/.test(row.source)).map((row) => row.source.slice(4)),
  )
  return identifiers.size === 1 ? [...identifiers][0] : undefined
})
function reportKey(row: FinancialPeriod) {
  return JSON.stringify([row.fiscalYear, row.fiscalPeriod, row.currency, row.source])
}
const selectedKey = ref('')
type Scope = 'COMPANY' | 'SHARE'
const scope = ref<Scope>('COMPANY')
const historyVersion = ref(0)
const editingRevision = ref<string | null>(null)
const existing = computed(() => reports.value.find((row) => reportKey(row) === selectedKey.value))
const reportEnd = computed(
  () =>
    existing.value?.periodEnd ??
    reports.value.find((row) => row.fiscalYear === year.value && row.fiscalPeriod === period.value)?.periodEnd ??
    `${year.value}-${periodEnds[period.value]}`,
)
const currencies = computed(() => choices([...props.currencies, currency.value, props.instrumentCurrency]))
const amounts = companyMetrics.filter((metric) => metric.unit === 'amount' || metric.unit === 'perShare')
const ratios = computed(() =>
  companyMetrics.filter(
    (metric) =>
      (metric.unit === '%' || metric.unit === '×') && (period.value === 'FY' || metric.key !== 'dividendYield'),
  ),
)
const values = reactive<Partial<Record<CompanyMetric['key'], string>>>({})
const decimal = new Intl.NumberFormat('de-DE', { useGrouping: false, maximumFractionDigits: 4 })
const calculatedRatios = computed(() => {
  const row = existing.value
  const draft: FinancialPeriod = {
    fiscalYear: year.value,
    fiscalPeriod: period.value,
    currency: currency.value,
    source: row?.source ?? 'MANUAL',
    periodEnd: reportEnd.value,
    periodEndClose: row?.periodEndClose,
  }
  for (const { key } of amounts) {
    const value = values[key]?.replace(',', '.')
    draft[key] = value && /^-?\d+(\.\d+)?$/.test(value) ? value : null
  }
  const prior = reports.value.find(
    (item) =>
      item.fiscalYear === draft.fiscalYear - 1 &&
      item.fiscalPeriod === draft.fiscalPeriod &&
      item.source === draft.source &&
      item.currency === draft.currency,
  )
  return Object.fromEntries(
    ratios.value.map(({ key }) => {
      const value = financialValue(key, draft, prior)
      return [key, value != null && Number.isFinite(value) ? decimal.format(value) : undefined]
    }),
  )
})
function switchSelection(event: Event, field: 'report' | 'scope') {
  const input = event.target as HTMLSelectElement
  if (dirty.value && !window.confirm('Ungespeicherte Eingaben verwerfen?')) {
    input.value = field === 'report' ? selectedKey.value : scope.value
    return
  }
  if (field === 'report') selectReport(input.value)
  else selectScope(input.value as Scope)
}

function selectScope(next: Scope) {
  scope.value = next
  const row = existing.value
  editingRevision.value = row ? ((next === 'COMPANY' ? row.companyRevision : row.shareRevision) ?? '0') : null
  published.value = (next === 'COMPANY' ? row?.companyPublishedOn : row?.sharePublishedOn) ?? ''
  for (const { key } of companyMetrics)
    values[key] = row?.[key] == null ? undefined : String(row[key]).replace('.', ',')
  dirty.value = false
  issue.value = saved.value = ''
}

function selectReport(key: string) {
  selectedKey.value = key
  const row = existing.value
  year.value = row?.fiscalYear ?? new Date().getFullYear()
  period.value = row?.fiscalPeriod ?? 'FY'
  currency.value = row?.currency ?? props.instrumentCurrency
  selectScope(row?.shareRevision && !row.companyRevision ? 'SHARE' : 'COMPANY')
}

async function loadReports(preferredReport?: FinancialPeriod, preserveEdits = false) {
  reportsBusy.value = true
  reportsError.value = ''
  try {
    const series = await fetchFinancialSeries(apiBase, props.id, new AbortController().signal)
    historyVersion.value++
    reports.value = series
      .flatMap((group) => group.periods)
      .sort(
        (a, b) =>
          b.fiscalYear - a.fiscalYear ||
          Number(b.fiscalPeriod === 'FY') - Number(a.fiscalPeriod === 'FY') ||
          b.fiscalPeriod.localeCompare(a.fiscalPeriod),
      )
    if ((!preferredReport && !preserveEdits) || !dirty.value) {
      const current = existing.value
      const imported = preferredReport && reports.value.find((item) => reportKey(item) === reportKey(preferredReport))
      const row =
        current && (!imported || current.source === imported.source) ? current : (imported ?? reports.value[0])
      selectReport(row ? reportKey(row) : '')
    }
  } catch (e) {
    reportsError.value = apiError(e)
  } finally {
    reportsBusy.value = false
  }
}
onMounted(() => loadReports())
defineExpose({ refresh: () => loadReports(undefined, true) })

async function saveReport() {
  issue.value = saved.value = ''
  busy.value = true
  try {
    const source = existing.value?.source ?? 'MANUAL'
    const selected = [...amounts, ...ratios.value].filter(
      (metric) => !existing.value || (scope.value === 'COMPANY') === (metric.unit === 'amount'),
    )
    const numbers = Object.fromEntries(selected.map(({ key }) => [key, values[key]?.replace(',', '.') || null]))
    const canReset = existing.value && existing.value.source !== 'MANUAL' && editingRevision.value !== '0'
    if (!canReset && Object.values(numbers).every((value) => value === null)) {
      issue.value = 'Bitte mindestens eine Kennzahl eingeben.'
      return
    }
    const row = {
      ...numbers,
      fiscalYear: year.value,
      fiscalPeriod: period.value,
      currency: currency.value,
      periodEnd: reportEnd.value,
      publishedOn: published.value || null,
    }
    const key = reportKey({ ...row, source })
    if (!existing.value && reports.value.some((item) => reportKey(item) === key)) {
      issue.value = 'Dieser Bericht ist bereits vorhanden. Bitte oben zum Bearbeiten auswählen.'
      return
    }
    await api('upsertFundamentals', {
      path: { instrumentId: props.id },
      body: {
        source,
        periods: [row],
        scope: existing.value ? scope.value : null,
        expectedRevision: editingRevision.value ?? '0',
      },
    })
    const previousScope = existing.value && scope.value
    selectedKey.value = key
    await loadReports()
    if (previousScope && !reportsError.value) selectScope(previousScope)
    if (!reportsError.value) saved.value = 'Bericht für ' + row.fiscalYear + ' gespeichert.'
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="surface">
    <h2>Berichte abrufen</h2>
    <CatalogReportImport
      :id="id"
      :sync-status="syncStatus"
      :known-cik="knownCik"
      :mapping-changed="mappingChanged"
      @imported="loadReports"
    />
  </section>
  <section class="surface mt-4">
    <h2>Gespeicherte Berichte</h2>
    <form @submit.prevent="saveReport">
      <label v-if="reports.length" class="report-picker"
        >Bericht auswählen
        <select :value="selectedKey" :disabled="busy || reportsBusy" @change="switchSelection($event, 'report')">
          <option value="">Neuen Bericht anlegen</option>
          <option v-for="row in reports" :key="reportKey(row)" :value="reportKey(row)">
            {{ row.fiscalYear }} · {{ row.fiscalPeriod === 'FY' ? 'Gesamtjahr' : row.fiscalPeriod }} ·
            {{ row.currency }} · {{ row.source === 'MANUAL' ? 'Manuell' : row.source }}
          </option>
        </select>
      </label>
      <p v-if="reportsBusy" role="status">Berichte werden geladen …</p>
      <p v-if="reportsError" role="alert">
        {{ reportsError }} <UButton type="button" variant="link" @click="loadReports()">Berichte erneut laden</UButton>
      </p>
      <p v-else-if="!reportsBusy && !reports.length">Noch keine Berichte gespeichert.</p>
      <details>
        <summary>{{ existing ? 'Kennzahlen bearbeiten' : 'Bericht manuell anlegen' }}</summary>
        <template v-if="existing">
          <fieldset :disabled="busy || reportsBusy">
            <label
              >Berichtsteil bearbeiten
              <select :value="scope" @change="switchSelection($event, 'scope')">
                <option value="COMPANY">Unternehmenszahlen</option>
                <option value="SHARE">Aktienwerte und Kennzahlen</option>
              </select>
            </label>
          </fieldset>
          <p v-if="scope === 'COMPANY'">
            Änderungen an den Unternehmenszahlen gelten für alle Aktienklassen dieser Gesellschaft.
          </p>
          <p v-else>Diese Änderung gilt nur für die gewählte Aktie. Gemeinsame Unternehmenszahlen bleiben erhalten.</p>
          <p v-if="existing.source !== 'MANUAL'">
            Manuelle Korrekturen bleiben bei erneuten Abrufen erhalten. Leere ein korrigiertes Feld, um wieder den
            Anbieterwert zu verwenden.
          </p>
          <p v-if="existing.corrected">Dieser Bericht enthält manuelle Korrekturen.</p>
        </template>
        <p>2,5 Mio. {{ currency }} als 2500000 eingeben.</p>
        <fieldset :disabled="busy || reportsBusy || !!reportsError" @input="dirty = true">
          <label v-if="!existing"
            >Geschäftsjahr<input v-model="year" type="number" min="1900" max="2100" required
          /></label>
          <label v-if="!existing"
            >Berichtszeitraum<select v-model="period">
              <option value="FY">Gesamtjahr</option>
              <option v-for="q in 4" :key="q" :value="'Q' + q">{{ q }}. Quartal</option>
            </select></label
          >
          <label>Veröffentlicht am (optional)<input v-model="published" type="date" :min="reportEnd" /></label>
          <label v-if="!existing"
            >Berichtswährung<select v-model="currency" required>
              <option value="">Bitte wählen</option>
              <option v-for="item in currencies" :key="item">{{ item }}</option>
            </select></label
          >
          <label
            v-for="metric in amounts.filter((m) => !existing || (scope === 'COMPANY') === (m.unit === 'amount'))"
            :key="metric.key"
            >{{ metric.label }} ({{ currency }})
            <input
              v-model.trim="values[metric.key]"
              :placeholder="metric.unit === 'perShare' ? 'z. B. 3,25' : 'z. B. 2500000'"
              inputmode="decimal"
              pattern="-?[0-9]+([.,][0-9]+)?"
            />
          </label>
        </fieldset>
        <details v-if="!existing || scope === 'SHARE'">
          <summary>Bewertung, Wachstum und Margen</summary>
          <p>
            Du kannst berechnete Werte überschreiben. Leere die Eingabe und speichere, um wieder den berechneten Wert zu
            verwenden.
          </p>
          <p v-if="existing && !(Number(existing.periodEndClose) > 0)">
            Kursbasierte Kennzahlen benötigen einen Schlusskurs in {{ currency }} zum Berichtsende oder aus den sieben
            Tagen davor.
          </p>
          <fieldset :disabled="busy || reportsBusy || !!reportsError" @input="dirty = true">
            <label v-for="metric in ratios" :key="metric.key"
              >{{ metric.label }} ({{ metric.unit }})
              <input
                :value="values[metric.key] ?? calculatedRatios[metric.key] ?? ''"
                :placeholder="metric.unit === '%' ? 'z. B. 4,5 für 4,5 %' : 'z. B. 2,75'"
                inputmode="decimal"
                pattern="-?[0-9]+([.,][0-9]+)?"
                @input="values[metric.key] = ($event.target as HTMLInputElement).value.trim()"
                @blur="values[metric.key] === '' && (values[metric.key] = undefined)"
              />
              <small v-if="values[metric.key] == null && calculatedRatios[metric.key] !== undefined" class="text-muted"
                >Berechnet</small
              >
            </label>
          </fieldset>
        </details>
        <p v-if="issue" role="alert">{{ issue }}</p>
        <p v-if="saved" role="status">{{ saved }}</p>
        <UButton type="submit" :loading="busy" :disabled="reportsBusy || !!reportsError">{{
          existing ? 'Änderungen speichern' : 'Bericht anlegen'
        }}</UButton>
      </details>
    </form>
    <CatalogReportHistory v-if="existing" :key="selectedKey + historyVersion" :id="id" :period="existing" />
  </section>
</template>
<style scoped>
details {
  margin-block: 1rem;
}
summary {
  cursor: pointer;
  font-weight: 600;
}
.report-picker {
  max-width: 32rem;
  margin-block: 0.75rem;
}
.surface {
  min-width: 0;
  padding: 1.25rem;
}
.surface h2 {
  font-size: 1.2rem;
  font-weight: 650;
}
.surface h3 {
  margin-top: 1rem;
  font-weight: 650;
}
.surface p {
  color: var(--muted);
  font-size: 0.875rem;
}
fieldset {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  gap: 0.8rem;
  margin: 1rem 0;
}
label {
  display: block;
  font-size: 0.85rem;
}
input:not([type='checkbox']),
textarea,
select {
  display: block;
  width: 100%;
  margin-top: 0.25rem;
  padding: 0.45rem 0.6rem;
  border: 1px solid var(--line);
  border-radius: 0.5rem;
}
input[type='checkbox'] {
  vertical-align: middle;
}
</style>
