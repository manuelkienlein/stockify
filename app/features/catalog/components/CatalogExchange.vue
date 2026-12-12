<script setup lang="ts">
import { exchangeApi } from '~/features/catalog/api/exchange'
import { apiError } from '~/shared/api/http'
import type { CatalogExchangeData } from '~/shared/api/generated/stockify'

const busy = defineModel<boolean>('busy', { required: true })
const api = exchangeApi(useApiBase())
const options = {
  CATALOG: ['Stammdaten', 'Instrumente, Emittenten und Fondsprofile'],
  PRICES: ['Tageskurse', 'Kursreihen mit Handelsplatz und Quelle'],
  REPORTS: ['Finanzberichte', 'Aktuelle Jahres- und Quartalszahlen mit Korrekturen'],
  VALUATIONS: ['Bewertungen', 'Historische KGV-Werte'],
  SPLITS: ['Aktiensplits', 'Ex-Tag und Splitverhältnis'],
  FX_RATES: ['Wechselkurse', 'Alle Währungen, unabhängig von der Auswahl'],
} satisfies Record<CatalogExchangeData, [string, string]>
const parts = ref(Object.keys(options) as CatalogExchangeData[])
const format = ref<'zip' | 'csv'>('zip')
const scope = ref<'all' | 'selection'>('all')
const selected = ref<string[]>([])
const filtered = computed(() => scope.value === 'selection' && parts.value.some((part) => part !== 'FX_RATES'))
const issue = ref('')
const toast = useToast()
const allowed = computed(() => parts.value.length && (!filtered.value || selected.value.length) && !busy.value)
watch(format, (next) => {
  if (next === 'csv') parts.value = [parts.value[0] ?? 'CATALOG']
})
async function download() {
  if (!allowed.value) return
  issue.value = ''
  busy.value = true
  try {
    await api.exportData({ ids: filtered.value ? selected.value : [], parts: parts.value }, format.value)
    toast.add({ title: 'Download gestartet', icon: 'i-lucide-download', color: 'success' })
  } catch (error) {
    issue.value = apiError(error)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <form class="grid gap-4" @submit.prevent="download">
    <fieldset class="surface grid min-w-0 gap-5 p-5" :disabled="busy">
      <div class="surface-heading flex-wrap">
        <div>
          <h2>Marktdaten teilen</h2>
          <p>Konten, Depots, Originaldateien und API-Zugänge bleiben privat.</p>
        </div>
        <div class="choice-bar" role="group" aria-label="Exportformat">
          <button type="button" :aria-pressed="format === 'zip'" @click="format = 'zip'">ZIP</button>
          <button type="button" :aria-pressed="format === 'csv'" @click="format = 'csv'">Einzelne CSV</button>
        </div>
      </div>
      <div class="datasets">
        <label v-for="([title, hint], key) in options" :key="key" :class="{ chosen: parts.includes(key) }">
          <input v-if="format === 'zip'" v-model="parts" type="checkbox" :value="key" />
          <input v-else name="data" type="radio" :checked="parts.includes(key)" @change="parts = [key]" />
          <span
            ><strong>{{ title }}</strong
            ><small>{{ hint }}</small></span
          >
        </label>
      </div>
      <UAlert
        v-if="parts.some((item) => item !== 'FX_RATES') && !parts.includes('CATALOG')"
        color="info"
        variant="subtle"
        icon="i-lucide-info"
        description="Für eine neue Instanz die Stammdaten mitgeben. Ohne Katalog müssen die Instrumente und Emittenten beim Empfänger bereits vorhanden sein."
      />
    </fieldset>
    <fieldset v-if="parts.some((item) => item !== 'FX_RATES')" :disabled="busy" class="surface grid min-w-0 gap-4 p-5">
      <div class="surface-heading flex-wrap items-center">
        <h2>Instrumente</h2>
        <div class="choice-bar" role="group" aria-label="Umfang">
          <button type="button" :aria-pressed="scope === 'all'" @click="scope = 'all'">Gesamter Katalog</button>
          <button type="button" :aria-pressed="scope === 'selection'" @click="scope = 'selection'">Auswahl</button>
        </div>
      </div>
      <ExportSelection v-if="filtered" v-model="selected" />
    </fieldset>
    <UAlert v-if="issue" role="alert" color="error" variant="subtle" :description="issue" />
    <div class="flex flex-wrap items-center justify-between gap-3">
      <span class="text-sm text-muted" role="status">
        {{ parts.length }} von 6 Datenarten
        <template v-if="filtered"> · {{ selected.length }} Instrumente ausgewählt</template>
        · UTF-8 · Englische Spaltennamen
      </span>
      <UButton type="submit" icon="i-lucide-download" :loading="busy" :disabled="!allowed"
        >{{ format.toUpperCase() }} herunterladen</UButton
      >
    </div>
  </form>
</template>

<style scoped>
.datasets {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 260px), 1fr));
  gap: 0.65rem;
}
.datasets label {
  display: flex;
  gap: 0.75rem;
  cursor: pointer;
  align-items: flex-start;
  border-radius: 0.6rem;
  border: 1px solid var(--line);
  padding: 0.9rem;
  font-size: 0.875rem;
}
.datasets label.chosen {
  border-color: #cfc7fc;
  background: #faf9ff;
}
.datasets input {
  margin-top: 0.2rem;
  accent-color: var(--primary);
}
.datasets small {
  display: block;
  margin-top: 0.2rem;
  font-size: 0.8rem;
  color: var(--muted);
}
</style>
