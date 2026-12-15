<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { exchangeApi, uploadIssue } from '~/features/catalog/api/exchange'
import { apiError } from '~/shared/api/http'
import { datasets, importTotals, fileSize } from '~/features/catalog/utils/exchange'
import { operations, type DatasetSummary } from '~/shared/api/generated/stockify'

const busy = defineModel<boolean>('busy', { required: true })
const apiBase = useApiBase()
const api = exchangeApi(apiBase)
const { refreshBackend } = usePortfolio()
const file = shallowRef<File>()
const input = useTemplateRef<HTMLInputElement>('input')
const issue = ref('')
const summary = ref<DatasetSummary[]>()
const completed = ref(false)
const dragging = ref(false)
const rows = computed(() => summary.value?.filter((row) => row.added + row.updated + row.skipped > 0) ?? [])
const totals = computed(() => importTotals(rows.value))
const changes = computed(() => totals.value.added + totals.value.updated)
const action = computed(() => {
  if (busy.value) return summary.value ? 'Import läuft …' : 'Datei wird geprüft …'
  if (!summary.value) return 'Datei prüfen'
  return changes.value === 1 ? '1 Zeile importieren' : changes.value.toLocaleString('de-DE') + ' Zeilen importieren'
})

function drop(event: DragEvent) {
  dragging.value = false
  if (busy.value || !event.dataTransfer?.files.length) return
  const files = event.dataTransfer.files
  if (files.length === 1) return choose(files[0])
  choose()
  issue.value = 'Bitte eine Datei auswählen. Mehrere CSVs kannst du in einem ZIP zusammenfassen.'
}

function choose(next?: File) {
  if (busy.value) return
  summary.value = undefined
  completed.value = false
  issue.value = next ? uploadIssue(next) : ''
  file.value = issue.value ? undefined : next
  if (input.value) input.value.value = ''
}

async function submit() {
  if (!file.value || busy.value || completed.value || (summary.value && !changes.value)) return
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
    if (!completed.value) summary.value = undefined
    issue.value = apiError(error)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="exchange-layout">
    <form class="surface grid min-w-0 gap-5 p-4 sm:p-5" @submit.prevent="submit">
      <div class="surface-heading">
        <div>
          <h2>Datei hochladen</h2>
          <p>Du siehst eine Vorschau, bevor Stockify Änderungen speichert.</p>
        </div>
      </div>
      <input ref="input" type="file" accept=".zip,.csv" hidden :disabled="busy" @change="choose(input?.files?.[0])" />
      <button
        v-if="!file"
        type="button"
        class="upload"
        :class="{ dragging }"
        :disabled="busy"
        @click="input?.click()"
        @dragover.prevent="dragging = true"
        @dragleave="dragging = false"
        @drop.prevent="drop"
      >
        <UIcon name="i-lucide-cloud-upload" class="size-9 text-primary" />
        <strong class="text-base font-semibold">{{
          dragging ? 'Datei hier loslassen' : 'CSV oder ZIP hier ablegen'
        }}</strong>
        <span class="text-sm text-muted">Bis 512 MiB · UTF-8 · Komma oder Semikolon</span>
        <span class="mt-3 rounded-md bg-primary px-4 py-2 text-sm font-medium text-white">Datei auswählen</span>
      </button>
      <div v-else class="flex min-w-0 items-center gap-3 rounded-lg border border-default p-3">
        <UIcon
          :name="file.name.toLowerCase().endsWith('.zip') ? 'i-lucide-file-archive' : 'i-lucide-file-spreadsheet'"
          class="size-6 shrink-0 text-primary"
        />
        <div class="grid min-w-0 flex-1 text-sm">
          <strong class="truncate font-semibold" :title="file.name">{{ file.name }}</strong>
          <span class="text-xs text-muted">{{ fileSize(file.size) }}</span>
        </div>
        <UButton
          v-if="!completed"
          type="button"
          color="neutral"
          variant="ghost"
          icon="i-lucide-x"
          aria-label="Datei entfernen"
          :disabled="busy"
          @click="choose()"
        />
      </div>
      <UAlert v-if="issue" role="alert" color="error" variant="subtle" :description="issue" />
      <section v-if="summary" class="grid min-w-0 gap-3" aria-live="polite">
        <h3 class="flex items-center gap-2 font-semibold" :class="{ 'text-positive': completed }">
          <UIcon :name="completed ? 'i-lucide-circle-check' : 'i-lucide-table-2'" class="size-5" />
          {{ completed ? 'Import abgeschlossen' : changes ? 'Importvorschau' : 'Keine Änderungen' }}
        </h3>
        <div v-if="rows.length" class="overflow-x-auto rounded-lg border border-default">
          <table class="data-table">
            <thead>
              <tr>
                <th scope="col" class="max-sm:sr-only">Datenart</th>
                <th scope="col" class="numeric">Neu</th>
                <th scope="col" class="numeric">Aktualisiert</th>
                <th scope="col" class="numeric">Übersprungen</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in rows" :key="row.dataset">
                <td class="max-sm:font-medium">{{ datasets[row.dataset] }}</td>
                <td class="numeric" :class="{ 'text-positive font-semibold': row.added }">
                  {{ row.added.toLocaleString('de-DE') }}
                </td>
                <td class="numeric">{{ row.updated.toLocaleString('de-DE') }}</td>
                <td class="numeric text-muted">{{ row.skipped.toLocaleString('de-DE') }}</td>
              </tr>
            </tbody>
            <tfoot v-if="rows.length > 1" class="border-t border-default bg-muted/50 font-semibold">
              <tr>
                <td>Gesamt</td>
                <td class="numeric">{{ totals.added.toLocaleString('de-DE') }}</td>
                <td class="numeric">{{ totals.updated.toLocaleString('de-DE') }}</td>
                <td class="numeric">{{ totals.skipped.toLocaleString('de-DE') }}</td>
              </tr>
            </tfoot>
          </table>
        </div>
        <p v-else class="text-sm text-muted">Die Datei enthält ausschließlich Überschriften.</p>
        <p v-if="!completed && rows.length" class="text-sm text-muted">
          {{
            changes
              ? 'Der Import ergänzt fehlende Daten. Neuere Versionen von EODHD- und EZB-Kursen können frühere Importe korrigieren.'
              : 'Alle Einträge sind bereits vorhanden. Es liegen keine anwendbaren Korrekturen vor.'
          }}
        </p>
      </section>
      <div v-if="file" class="flex flex-wrap justify-end gap-2">
        <UButton
          v-if="completed || (summary && !changes)"
          type="button"
          icon="i-lucide-upload"
          variant="outline"
          @click="choose()"
          >Weitere Datei</UButton
        >
        <template v-else>
          <UButton v-if="summary" type="button" variant="ghost" color="neutral" :disabled="busy" @click="choose()"
            >Abbrechen</UButton
          >
          <UButton v-else type="button" color="neutral" variant="ghost" :disabled="busy" @click="input?.click()"
            >Datei wechseln</UButton
          >
          <UButton
            type="submit"
            :icon="summary ? 'i-lucide-import' : 'i-lucide-file-search'"
            :loading="busy"
            :disabled="busy"
            >{{ action }}</UButton
          >
        </template>
      </div>
      <div class="flex items-start gap-2 border-t border-default pt-4 text-sm text-muted">
        <UIcon name="i-lucide-arrow-left-right" class="mt-0.5 size-4 shrink-0" />
        <span
          >Trade-Republic-Dateien kannst du unter
          <NuxtLink class="font-medium text-primary underline" :to="pagePaths.importTransactions"
            >Transaktionen</NuxtLink
          >
          importieren.</span
        >
      </div>
    </form>
    <aside class="surface grid min-w-0 gap-4 p-4 sm:p-5">
      <div class="surface-heading"><h2>CSV-Vorlagen</h2></div>
      <div class="grid gap-2">
        <a class="template-link" href="/prices.csv" download>
          <UIcon name="i-lucide-file-spreadsheet" class="size-5 shrink-0 text-primary" />
          <span>Tageskurse <small>prices.csv</small></span>
          <UIcon name="i-lucide-download" class="ml-auto size-4 text-muted" />
        </a>
        <a class="template-link" :href="apiBase.replace(/\/$/, '') + operations.getCatalogTemplates.path" download>
          <UIcon name="i-lucide-file-archive" class="size-5 shrink-0 text-primary" />
          <span
            >Alle Vorlagen <small>ZIP · {{ Object.keys(datasets).length }} CSV-Dateien</small></span
          >
          <UIcon name="i-lucide-download" class="ml-auto size-4 text-muted" />
        </a>
      </div>
      <div class="grid gap-2 text-sm">
        <h3 class="font-semibold">Tageskurse importieren</h3>
        <p class="text-muted">Für bekannte Wertpapiere reichen vier Spalten.</p>
        <div class="flex flex-wrap gap-1">
          <code v-for="field in ['isin', 'quote_date', 'currency', 'close_price']" :key="field" class="tag">{{
            field
          }}</code>
        </div>
        <p class="text-muted">Ohne ISIN kannst du ein eindeutiges <code>symbol</code> verwenden.</p>
      </div>
      <details class="border-t border-default pt-3 text-sm text-muted">
        <summary class="cursor-pointer font-medium text-default">Hinweise zum Dateiformat</summary>
        <p class="mt-2">
          Einzelne CSVs erkennt Stockify an den Spalten. Im ZIP liegen die Dateien direkt oder unter
          <code>stockify-data/</code>.
        </p>
        <p class="mt-2">
          Neue Instrumente kannst du mit <code>instruments.csv</code> mitliefern. Datumsformat JJJJ-MM-TT, Zahlen mit
          Dezimalpunkt. Ohne die Spalte <code>source</code> lautet die Quelle <code>CSV</code>.
        </p>
      </details>
    </aside>
  </div>
</template>

<style scoped>
.upload {
  display: grid;
  justify-items: center;
  gap: 0.5rem;
  padding: 2rem 1rem;
  border-radius: 0.75rem;
  border: 1px dashed #b6aceb;
  background: #faf9ff;
}
.upload > * {
  pointer-events: none;
}
.upload:hover,
.upload.dragging {
  border-color: var(--primary);
  background: #f3f0ff;
}
.template-link {
  display: flex;
  align-items: center;
  gap: 0.7rem;
  border: 1px solid var(--line);
  padding: 0.75rem;
  border-radius: 0.6rem;
  font-size: 0.875rem;
  font-weight: 600;
}
.template-link small {
  display: block;
  font-weight: 400;
  font-size: 0.75rem;
  color: var(--muted);
}
.template-link:hover {
  border-color: #b6aceb;
  background: #faf9ff;
}
@media (width < 40rem) {
  .data-table,
  .data-table :is(thead, tbody, tfoot) {
    display: block;
  }
  .data-table tr {
    display: grid;
    grid-template-columns: 1fr 1fr 1.35fr;
  }
  .data-table :is(th, td) {
    padding: 0.5rem;
  }
  .data-table td:first-child {
    grid-column: 1 / -1;
    padding-bottom: 0;
    border-bottom: none;
  }
  .data-table td.numeric {
    font-size: 0.8125rem;
    padding-top: 0.25rem;
  }
}
</style>
