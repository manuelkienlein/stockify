<script setup lang="ts">
import { exchangeApi } from '~/features/catalog/api/exchange'
import { allDatasets, datasetGroups, datasets, exportFormat, toggleMatches } from '~/features/catalog/utils/exchange'
import { apiError } from '~/shared/api/http'
import type { CatalogExchangeData as Dataset } from '~/shared/api/generated/stockify'

const busy = defineModel<boolean>('busy', { required: true })
const api = exchangeApi(useApiBase())
const toast = useToast()
const parts = ref<Dataset[]>(['PRICES'])
const allSelected = computed(() => parts.value.length === allDatasets.length)
const groups = computed(() =>
  datasetGroups.map((group) => ({
    ...group,
    count: group.parts.filter((part) => parts.value.includes(part)).length,
  })),
)
const zipSingle = ref(false)
const format = computed(() => exportFormat(parts.value, zipSingle.value))
const includeDependencies = ref(false)
const canInclude = computed(() => format.value === 'zip' && parts.value.length > 0 && !allSelected.value)
const scope = ref<'all' | 'selection'>('all')
const selected = ref<string[]>([])
const canFilter = computed(() => parts.value.some((part) => part !== 'FX_RATES'))
const filtered = computed(() => scope.value === 'selection' && canFilter.value)
const issue = ref('')
const incomplete = computed(() => {
  if (!parts.value.length) return 'Wähle mindestens eine Datenart aus.'
  if (filtered.value && !selected.value.length) return 'Wähle mindestens ein Instrument aus.'
  return ''
})
const singlePart = computed(() => (parts.value.length === 1 ? parts.value[0] : undefined))
const filename = computed(() =>
  format.value === 'csv' && singlePart.value ? singlePart.value.toLowerCase() + '.csv' : 'stockify-market-data.zip',
)

watch([parts, scope, selected, format, includeDependencies], () => {
  issue.value = ''
})

async function download() {
  if (busy.value || incomplete.value) return
  issue.value = ''
  busy.value = true
  try {
    await api.exportData(
      {
        ids: filtered.value ? selected.value : [],
        parts: parts.value,
        includeDependencies: canInclude.value && includeDependencies.value,
      },
      format.value,
    )
    toast.add({ title: 'Download gestartet', icon: 'i-lucide-download', color: 'success' })
  } catch (error) {
    issue.value = apiError(error)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <form class="exchange-layout" @submit.prevent="download">
    <div class="grid min-w-0 content-start gap-4">
      <fieldset class="surface min-w-0" :disabled="busy" aria-labelledby="data-heading">
        <div class="surface-heading items-center! flex-wrap p-4 sm:px-5">
          <div class="flex items-center gap-2">
            <h2 id="data-heading">Datenarten</h2>
            <span class="tag tabular-nums" role="status">{{ parts.length }} von {{ allDatasets.length }}</span>
          </div>
          <div class="flex flex-wrap items-center justify-end gap-2 max-sm:w-full">
            <UButton
              v-if="parts.length && !allSelected"
              type="button"
              color="neutral"
              size="sm"
              variant="ghost"
              @click="parts = []"
            >
              Auswahl leeren
            </UButton>
            <UButton
              type="button"
              size="sm"
              variant="soft"
              :icon="allSelected ? 'i-lucide-square' : 'i-lucide-list-checks'"
              @click="parts = toggleMatches(parts, allDatasets)"
            >
              {{ allSelected ? 'Alle abwählen' : 'Alle auswählen' }}
            </UButton>
          </div>
        </div>
        <section v-for="group in groups" :key="group.label" class="data-group">
          <label class="inline-flex cursor-pointer items-center gap-2 text-sm font-semibold">
            <input
              type="checkbox"
              :checked="group.count === group.parts.length"
              :indeterminate="group.count > 0 && group.count < group.parts.length"
              :aria-label="'Alle ' + group.label"
              @change="parts = toggleMatches(parts, group.parts)"
            />
            {{ group.label }}
            <span class="text-xs font-normal text-muted tabular-nums">{{ group.count }}/{{ group.parts.length }}</span>
          </label>
          <div class="data-options">
            <label v-for="part in group.parts" :key="part" class="data-option">
              <input v-model="parts" type="checkbox" :value="part" />
              {{ datasets[part] }}
            </label>
          </div>
        </section>
      </fieldset>
      <fieldset v-show="canFilter" :disabled="busy" class="surface grid min-w-0 gap-4 p-4 sm:p-5">
        <div class="surface-heading flex-wrap items-center!">
          <h2>Instrumente</h2>
          <div class="choice-bar" role="group" aria-label="Instrumentenauswahl">
            <button type="button" :aria-pressed="scope === 'all'" @click="scope = 'all'">Gesamter Katalog</button>
            <button type="button" :aria-pressed="scope === 'selection'" @click="scope = 'selection'">Auswahl</button>
          </div>
        </div>
        <ExportSelection v-if="scope === 'selection'" v-model="selected" />
      </fieldset>
    </div>

    <fieldset
      class="surface export-summary grid min-w-0 gap-4 p-4 sm:p-5"
      :disabled="busy"
      aria-labelledby="download-heading"
    >
      <div class="surface-heading">
        <h2 id="download-heading">Dein Export</h2>
      </div>
      <div class="format-switch choice-bar" role="group" aria-label="Dateiformat">
        <button type="button" :disabled="parts.length > 1" :aria-pressed="format === 'csv'" @click="zipSingle = false">
          <UIcon name="i-lucide-file-spreadsheet" class="size-4" /> CSV
        </button>
        <button type="button" :aria-pressed="format === 'zip'" @click="zipSingle = true">
          <UIcon name="i-lucide-file-archive" class="size-4" /> ZIP
        </button>
      </div>
      <p class="text-sm text-muted">
        {{
          parts.length > 1
            ? 'Mehrere Datenarten werden automatisch als ZIP gebündelt.'
            : 'CSV für eine Datenart, ZIP für mehrere Dateien oder große Kursreihen.'
        }}
      </p>
      <label v-if="canInclude" class="flex cursor-pointer items-start gap-2 text-sm">
        <input v-model="includeDependencies" class="mt-0.5" type="checkbox" />
        <span class="font-medium"
          >Benötigte Stammdaten mitliefern
          <small class="mt-1 block text-xs font-normal text-muted"
            >Ergänzt verknüpfte Daten für den Import in einen anderen Katalog.</small
          >
        </span>
      </label>
      <div v-if="parts.length" class="summary-details" aria-live="polite">
        <strong class="font-semibold wrap-anywhere">{{ filename }}</strong>
        <span>
          {{ singlePart ? datasets[singlePart] : parts.length + ' Datenarten' }}
          <template v-if="canInclude && includeDependencies"> + Stammdaten</template>
        </span>
        <span v-if="canFilter">{{
          filtered
            ? selected.length.toLocaleString('de-DE') + (selected.length === 1 ? ' Instrument' : ' Instrumente')
            : 'Gesamter Katalog'
        }}</span>
        <span v-if="parts.includes('FX_RATES')">Wechselkurse für alle Währungen</span>
        <span v-if="format === 'zip' && parts.includes('PRICES')">Max. 256 MiB je Kursdatei</span>
      </div>
      <p v-if="incomplete" role="status" class="text-sm text-muted">{{ incomplete }}</p>
      <UAlert v-if="issue" role="alert" color="error" variant="subtle" :description="issue" />
      <UButton block size="lg" type="submit" icon="i-lucide-download" :loading="busy" :disabled="!!incomplete || busy">
        {{ busy ? 'Export wird erstellt …' : format.toUpperCase() + ' herunterladen' }}
      </UButton>
      <p class="flex items-start gap-2 text-xs leading-5 text-muted">
        <UIcon name="i-lucide-lock-keyhole" class="mt-0.5 size-4 shrink-0" />
        Konten, Depots und Zugangsdaten bleiben privat.
      </p>
    </fieldset>
  </form>
</template>

<style scoped>
input[type='checkbox'] {
  width: 1rem;
  height: 1rem;
  flex: none;
  cursor: pointer;
  accent-color: var(--primary);
}
.data-group {
  border-top: 1px solid var(--line);
  padding: 1rem 1.25rem;
}
.data-options {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 10.5rem), 1fr));
  gap: 0.5rem;
  margin-top: 0.65rem;
}
.data-option {
  display: flex;
  align-items: center;
  cursor: pointer;
  gap: 0.55rem;
  padding: 0.65rem;
  border: 1px solid var(--line);
  border-radius: 0.55rem;
  font-size: 0.84rem;
  font-weight: 500;
}
.data-option:hover {
  border-color: #b7acf9;
}
.data-option:has(input:checked) {
  border-color: #c9c0fc;
  background: #f5f3ff;
  color: #5034c4;
}
.data-option:focus-within {
  outline: 2px solid var(--primary);
  outline-offset: 1px;
}
.data-option input:focus-visible {
  outline: none;
}
.format-switch {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
}
.format-switch button {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 0.4rem;
  padding: 0.5rem;
  font-size: 0.875rem;
}
.format-switch button:disabled {
  opacity: 0.55;
}
.summary-details {
  display: grid;
  gap: 0.3rem;
  border-block: 1px solid var(--line);
  padding-block: 0.9rem;
  font-size: 0.8125rem;
  color: var(--muted);
}
.summary-details strong {
  color: var(--ink);
  font-size: 0.875rem;
}
@media (min-width: 1080px) and (min-height: 680px) {
  .export-summary {
    position: sticky;
    top: 1.25rem;
  }
}
@media (max-width: 540px) {
  .data-group {
    padding: 0.85rem;
  }
  .data-options {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .data-option {
    font-size: 0.8rem;
    padding: 0.6rem 0.4rem;
    gap: 0.4rem;
    hyphens: auto;
    overflow-wrap: anywhere;
  }
}
</style>
