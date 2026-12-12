<script setup lang="ts">
import { exchangeApi, uploadIssue } from '~/features/catalog/api/exchange'
import { apiError } from '~/shared/api/http'
import type { Result as Summary } from '~/shared/api/generated/stockify'

const busy = defineModel<boolean>('busy', { required: true })
const apiBase = useApiBase()
const api = exchangeApi(apiBase)
const { refreshBackend } = usePortfolio()
const file = shallowRef<File>()
const input = useTemplateRef<HTMLInputElement>('input')
const issue = ref('')
const summary = ref<Summary>()
const completed = ref(false)
const labels = {
  instruments: 'Instrumente',
  prices: 'Tageskurse',
  reports: 'Finanzberichte',
  valuations: 'Bewertungen',
  splits: 'Aktiensplits',
  fxRates: 'Wechselkurse',
} satisfies Record<keyof Summary, string>
const rows = computed(() => {
  const values = summary.value
  if (!values) return []
  return (Object.keys(labels) as Array<keyof Summary>)
    .map((key) => ({ label: labels[key], ...values[key] }))
    .filter((row) => row.added + row.existing > 0)
})

function choose(next?: File) {
  if (busy.value) return
  completed.value = false
  summary.value = undefined
  issue.value = next ? uploadIssue(next) : ''
  file.value = issue.value ? undefined : next
  if (input.value) input.value.value = ''
}

async function submit() {
  if (!file.value || busy.value || completed.value) return
  const preview = !summary.value
  issue.value = ''
  busy.value = true
  try {
    summary.value = await api.importData(file.value, preview)
    if (!preview) {
      completed.value = true
      await refreshBackend()
    }
  } catch (error) {
    summary.value = undefined
    issue.value = apiError(error)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <form class="surface grid gap-5 p-5" @submit.prevent="submit">
    <div class="surface-heading flex-wrap">
      <div>
        <h2>Marktdaten importieren</h2>
        <p>Stockify prüft die gesamte Datei vor der Übernahme. Vorhandene Werte bleiben erhalten.</p>
      </div>
      <UButton
        :href="apiBase.replace(/\/$/, '') + '/api/v1/catalog/exchange/templates.zip'"
        external
        download
        color="neutral"
        variant="outline"
        icon="i-lucide-file-archive"
        >CSV-Vorlagen</UButton
      >
    </div>
    <input
      ref="input"
      type="file"
      accept=".zip,.csv"
      class="sr-only"
      tabindex="-1"
      aria-label="Marktdaten auswählen"
      :disabled="busy"
      @change="choose(input?.files?.[0])"
    />
    <button
      type="button"
      class="upload"
      :disabled="busy"
      @click="input?.click()"
      @dragover.prevent
      @drop.prevent="choose($event.dataTransfer?.files[0])"
    >
      <UIcon :name="file ? 'i-lucide-file-check-2' : 'i-lucide-cloud-upload'" class="size-7 text-primary" />
      <strong>{{ file?.name ?? 'CSV oder ZIP auswählen oder hier ablegen' }}</strong>
      <span class="text-muted">{{
        file
          ? (file.size / 1024 / 1024).toLocaleString('de-DE', { maximumFractionDigits: 2 }) + ' MiB · Datei wechseln'
          : 'Bis 512 MiB · UTF-8 · Komma oder Semikolon'
      }}</span>
    </button>
    <UAlert v-if="issue" role="alert" color="error" variant="subtle" :description="issue" />
    <section v-if="summary" class="grid gap-3" aria-live="polite">
      <h3 class="font-semibold">{{ completed ? 'Import abgeschlossen' : 'Vorschau · Noch nichts gespeichert' }}</h3>
      <div v-if="rows.length" class="overflow-x-auto">
        <table class="data-table">
          <thead>
            <tr>
              <th>Datenart</th>
              <th class="numeric">Neu</th>
              <th class="numeric">Vorhanden</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in rows" :key="row.label">
              <td>{{ row.label }}</td>
              <td class="numeric font-semibold text-positive">{{ row.added.toLocaleString('de-DE') }}</td>
              <td class="numeric">{{ row.existing.toLocaleString('de-DE') }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="text-muted">Die Datei enthält ausschließlich Überschriften.</p>
      <p v-if="summary.instruments.existing" class="text-sm text-muted">
        Bei vorhandenen Instrumenten werden leere Profilfelder ergänzt.
      </p>
    </section>
    <div class="flex flex-wrap items-center justify-between gap-3">
      <span class="text-sm text-muted"
        >Für Brokerdateien zu
        <NuxtLink class="text-primary underline" to="/transaktionen?import=1">Transaktionen</NuxtLink> wechseln.</span
      >
      <UButton v-if="completed || (summary && !rows.length)" type="button" variant="outline" @click="choose()"
        >Weitere Datei</UButton
      >
      <UButton
        v-else
        type="submit"
        :icon="summary ? 'i-lucide-import' : 'i-lucide-file-search'"
        :loading="busy"
        :disabled="!file || busy"
        >{{ summary ? 'Jetzt importieren' : 'Datei prüfen' }}</UButton
      >
    </div>
    <details class="text-sm text-muted">
      <summary class="cursor-pointer">Welche Daten kann ich hochladen?</summary>
      <p class="mt-2">
        Eine einzelne CSV wird an den Spalten erkannt. Ein ZIP darf catalog.csv, prices.csv, reports.csv,
        valuations.csv, splits.csv und fx_rates.csv enthalten. Lege die Dateien direkt ins ZIP oder in den Ordner
        <code>stockify-data/</code>. Kursdateien können auch prices-0001.csv, prices-0002.csv usw. heißen.
      </p>
      <p class="mt-2">
        Für Kursreihen reichen instrument_id oder isin sowie currency, source, quote_date und close_price. Optional
        venue und symbol zusammen angeben. Datum im Format JJJJ-MM-TT, Zahlen mit Dezimalpunkt.
      </p>
      <a class="mt-2 inline-block text-primary underline" href="/prices.csv" download>Vorlage für Tageskurse</a>
    </details>
  </form>
</template>

<style scoped>
.upload {
  display: grid;
  justify-items: center;
  gap: 0.35rem;
  padding: 2rem 1rem;
  font-size: 0.875rem;
  overflow-wrap: anywhere;
  border-radius: 0.75rem;
  border: 1px dashed #c9c4ef;
  background: #faf9ff;
}
.upload:hover {
  border-color: var(--primary);
}
</style>
