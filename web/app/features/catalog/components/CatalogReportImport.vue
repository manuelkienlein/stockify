<script setup lang="ts">
import { reportSources } from '~/features/catalog/utils/sync-source'
import { catalogClient } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { companyMetrics } from '~/features/research/utils/company-metrics'
import { longDate } from '~/shared/utils/format'
import type { FinancialPeriod } from '~/features/research/api/research-backend'
import type { Status, FundamentalsInput as Report, ImportPreview as Preview } from '~/shared/api/generated/stockify'

const props = defineProps<{ id: string; knownCik?: string; syncStatus?: Status; mappingChanged: boolean }>()
const emit = defineEmits<{ imported: [report: FinancialPeriod] }>()
const apiBase = useApiBase()
const api = catalogClient(apiBase)
const options = computed(() => reportSources(!!props.syncStatus?.marketDataConfigured))
const selection = ref(0)
const choice = computed(() => options.value[selection.value] ?? options.value[0]!)
const sourceHint = computed(() => {
  const config = props.syncStatus
  if (!config) return ''
  if (props.mappingChanged) return 'Speichere die geänderten Stammdaten vor dem Abruf.'
  if (choice.value.source === 'MARKET_DATA')
    return config.marketDataEligible ? '' : 'Für Market Data fehlt eine gültige ISIN.'
  if (choice.value.provider === 'SEC')
    return config.secConfigured
      ? ''
      : 'Für SEC EDGAR direkt eine Kontakt-E-Mail in STOCKIFY_MARKET_SEC_CONTACT in Core hinterlegen.'
  if (!config.eodhdConfigured) return 'Für den Direktabruf fehlt der EODHD-API-Token in Core.'
  return config.symbol ? '' : 'Speichere zuerst das EODHD-Symbol und die Kurswährung.'
})
watch(options, () => {
  selection.value = 0
})
watch([selection, () => props.syncStatus, () => props.mappingChanged], clearPreview)
const preview = ref<Preview>()
const selected = ref<string[]>([])
const busy = ref<'preview' | 'save'>()
const issue = ref('')
const status = ref('')
const metrics = computed(() =>
  companyMetrics.filter(
    ({ unit, key }) =>
      (unit === 'amount' || unit === 'perShare') && preview.value?.periods.some((row) => row[key] != null),
  ),
)
const number = new Intl.NumberFormat('de-DE', { maximumFractionDigits: 8 })

function periodKey({ fiscalYear, fiscalPeriod, currency }: Report) {
  return [fiscalYear, fiscalPeriod, currency].join('/')
}

function clearPreview() {
  preview.value = undefined
  selected.value = []
  issue.value = status.value = ''
}

async function fetchReports() {
  if (busy.value || !props.syncStatus || sourceHint.value) return
  const config = props.syncStatus
  clearPreview()
  busy.value = 'preview'
  try {
    const result = await api('previewReportImport', {
      path: { instrumentId: props.id },
      body: {
        source: choice.value.source,
        provider: choice.value.provider,
        cik: choice.value.provider === 'SEC' ? props.knownCik : undefined,
      },
    })
    if (config !== props.syncStatus || props.mappingChanged) return
    preview.value = result
    selected.value = result.periods.map(periodKey)
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    busy.value = undefined
  }
}

async function saveReports() {
  if (!preview.value || !selected.value.length) return
  issue.value = ''
  busy.value = 'save'
  try {
    const { previewId, source } = preview.value
    const rows = preview.value.periods.filter((row) => selected.value.includes(periodKey(row)))
    const periods = rows.map(({ fiscalYear, fiscalPeriod, currency }) => ({ fiscalYear, fiscalPeriod, currency }))
    const { upserted } = await api('createReportImport', {
      path: { instrumentId: props.id },
      body: { previewId, periods },
    })
    clearPreview()
    status.value =
      upserted === 0
        ? 'Alle ausgewählten Berichte sind bereits aktuell.'
        : upserted === 1
          ? '1 Bericht gespeichert.'
          : `${upserted} Berichte gespeichert.`
    if (rows[0]) emit('imported', { ...rows[0], source })
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    busy.value = undefined
  }
}
</script>

<template>
  <div class="report-import">
    <form class="import-controls" @submit.prevent="fetchReports">
      <label
        >Abrufquelle
        <select v-model="selection" :disabled="!!busy || !syncStatus">
          <option v-for="(option, index) in options" :key="option.label" :value="index">{{ option.label }}</option>
        </select>
      </label>
      <UButton
        type="submit"
        icon="i-lucide-download"
        :loading="busy === 'preview'"
        :disabled="!!busy || !syncStatus || !!sourceHint"
        >Vorschau laden</UButton
      >
    </form>
    <p v-if="sourceHint" role="status" class="text-muted">{{ sourceHint }}</p>
    <p v-else-if="syncStatus" class="text-muted">
      <template v-if="choice.provider === 'SEC'">
        Jahres- und Quartalszahlen ·
        {{
          knownCik
            ? 'CIK ' + knownCik
            : choice.source === 'MARKET_DATA'
              ? 'Suche per ISIN'
              : 'Suche per US-ISIN und Ticker'
        }}
        <span v-if="!knownCik"> · CIK unter „Stammdaten → Gesellschaft“ hinterlegen</span>
      </template>
      <template v-else>Jahreszahlen{{ choice.source === 'DIRECT' ? ' · 10 EODHD-Credits' : '' }}</template>
    </p>
    <p v-if="issue" role="alert" class="text-error">{{ issue }}</p>
    <p v-if="status" role="status">{{ status }}</p>
    <div v-if="preview" class="preview">
      <p role="status">
        <strong>{{ preview.issuer }}</strong> · {{ preview.source }} · {{ preview.periods.length }} verfügbare Berichte
      </p>
      <div class="preview-scroll">
        <table aria-label="Vorschau der abrufbaren Unternehmensberichte">
          <thead>
            <tr>
              <th scope="col">
                <input
                  type="checkbox"
                  aria-label="Alle Berichte auswählen"
                  :checked="selected.length === preview.periods.length"
                  :indeterminate="selected.length > 0 && selected.length < preview.periods.length"
                  :disabled="!!busy"
                  @change="selected = ($event.target as HTMLInputElement).checked ? preview.periods.map(periodKey) : []"
                />
              </th>
              <th scope="col">Bericht</th>
              <th scope="col">Stichtag</th>
              <th scope="col">Währung</th>
              <th v-for="metric in metrics" :key="metric.key" scope="col" class="number">{{ metric.label }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in preview.periods" :key="periodKey(row)">
              <td>
                <input
                  v-model="selected"
                  type="checkbox"
                  :value="periodKey(row)"
                  :disabled="!!busy"
                  :aria-label="`${row.fiscalYear} ${row.fiscalPeriod === 'FY' ? 'Gesamtjahr' : row.fiscalPeriod} ${row.currency} auswählen`"
                />
              </td>
              <th scope="row">
                {{ row.fiscalYear }} · {{ row.fiscalPeriod === 'FY' ? 'Gesamtjahr' : row.fiscalPeriod }}
              </th>
              <td>{{ longDate(row.periodEnd) }}</td>
              <td>{{ row.currency }}</td>
              <td v-for="metric in metrics" :key="metric.key" class="number">
                {{ row[metric.key] == null ? '–' : number.format(Number(row[metric.key])) }}
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div class="preview-actions">
        <UButton type="button" :loading="busy === 'save'" :disabled="!!busy || !selected.length" @click="saveReports">{{
          selected.length === 1 ? '1 Bericht speichern' : `${selected.length} Berichte speichern`
        }}</UButton>
        <UButton type="button" variant="ghost" :disabled="!!busy" @click="clearPreview">Vorschau schließen</UButton>
      </div>
    </div>
  </div>
</template>

<style scoped>
.report-import {
  margin-top: 0.75rem;
}
.import-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: end;
  gap: 0.75rem;
}
label {
  font-size: 0.85rem;
}
select {
  display: block;
  width: 100%;
  margin-top: 0.25rem;
  padding: 0.45rem 0.6rem;
  border: 1px solid var(--line);
  border-radius: 0.5rem;
}
p {
  margin-top: 0.6rem;
  font-size: 0.875rem;
}
.preview-scroll {
  max-height: 24rem;
  max-width: 100%;
  overflow: auto;
  margin-block: 0.6rem;
  border: 1px solid var(--line);
  border-radius: 0.5rem;
}
table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.8rem;
}
th,
td {
  padding: 0.45rem 0.55rem;
  border-bottom: 1px solid var(--line);
  white-space: nowrap;
  text-align: left;
}
th {
  font-weight: 600;
}
.number {
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.preview-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 0.5rem;
}
</style>
