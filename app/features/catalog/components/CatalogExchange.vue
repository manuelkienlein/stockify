<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import type { Result as Summary } from '~/shared/api/generated/stockify'

const props = defineProps<{ selected: string[] }>()
const emit = defineEmits<{ imported: [] }>()
const apiBase = useApiBase()
const api = catalogClient(apiBase)
const file = ref<File>()
const input = useTemplateRef<HTMLInputElement>('input')
const busy = ref('')
const error = ref('')

const summary = ref<Summary>()
const status = ref('')
const labels = {
  instruments: 'Instrumente',
  prices: 'Tageskurse',
  reports: 'Berichtsdatensätze',
  valuations: 'Bewertungen',
} as const
const base = '/api/v1/catalog/exchange'

function selectFile(event: Event) {
  file.value = (event.target as HTMLInputElement).files?.[0]
  error.value = status.value = ''
  summary.value = undefined
}
const options = { CATALOG: 'Katalogdaten', PRICES: 'Tageskurse', REPORTS: 'Berichte und Bewertungen' } as const
const parts = ref(Object.keys(options))

async function download() {
  busy.value = 'zip'
  error.value = status.value = ''
  try {
    const response = await fetch(apiBase.replace(/\/$/, '') + base + '/export/zip', {
      method: 'POST',
      credentials: 'include',
      headers: { 'Content-Type': 'application/json', 'X-Stockify-Request': '1' },
      body: JSON.stringify({
        ids: props.selected,
        parts: parts.value.includes('REPORTS') ? [...parts.value, 'VALUATIONS'] : parts.value,
      }),
    })
    if (!response.ok) throw { statusCode: response.status, data: await response.json().catch(() => null) }
    const url = URL.createObjectURL(await response.blob())
    const link = document.createElement('a')
    link.href = url
    link.download = 'stockify-katalog.zip'
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
    status.value = 'Export heruntergeladen.'
  } catch (e) {
    error.value = apiError(e)
  } finally {
    busy.value = ''
  }
}
async function upload() {
  const upload = file.value
  if (!upload) return
  const format = upload.name.split('.').at(-1)?.toLowerCase()
  summary.value = undefined
  error.value = status.value = ''
  if (format !== 'zip') {
    error.value = 'Bitte eine ZIP-Datei auswählen.'
    return
  }
  if (upload.size > 512 * 1024 * 1024) {
    error.value = 'Die Datei darf maximal 512 MiB groß sein.'
    return
  }
  busy.value = 'import'
  try {
    summary.value = await api<Summary>(base + '/import/zip', {
      method: 'POST',
      body: upload,
      headers: { 'Content-Type': 'application/octet-stream' },
    })
    file.value = undefined
    if (input.value) input.value.value = ''
    emit('imported')
  } catch (e) {
    error.value = apiError(e)
  } finally {
    busy.value = ''
  }
}
</script>
<template>
  <section class="surface exchange" aria-label="Katalog austauschen">
    <div>
      <h2>Exportieren</h2>
      <p>
        {{
          selected.length
            ? selected.length + ' Instrumente ausgewählt.'
            : 'Gesamter Katalog. Für einen Teilauszug Instrumente in der Tabelle auswählen.'
        }}
      </p>
      <fieldset :disabled="!!busy">
        <legend>Inhalt des ZIP-Archivs</legend>
        <label v-for="(label, key) in options" :key="key"
          ><input v-model="parts" type="checkbox" :value="key" /> {{ label }}</label
        >
      </fieldset>
      <div class="actions">
        <UButton variant="outline" :loading="busy === 'zip'" :disabled="!!busy || !parts.length" @click="download"
          >ZIP herunterladen</UButton
        >
      </div>
    </div>
    <form @submit.prevent="upload">
      <h2>Importieren</h2>
      <p>
        Stockify-ZIP bis 512 MiB. Alle enthaltenen Daten werden importiert. Bestehende Werte haben Vorrang.
        <a href="/stockify-katalog-vorlage.zip" download>ZIP-Vorlage für Katalogdaten</a>
      </p>
      <div class="actions">
        <input
          ref="input"
          type="file"
          accept=".zip"
          aria-label="Katalogdatei"
          :disabled="!!busy"
          @change="selectFile"
        />
        <UButton type="submit" :loading="busy === 'import'" :disabled="!file || !!busy">Datei importieren</UButton>
      </div>
    </form>
    <p v-if="error" class="feedback" role="alert">{{ error }}</p>
    <p v-if="status" class="feedback" role="status">{{ status }}</p>
    <div v-if="summary" class="feedback" role="status">
      <strong>Import abgeschlossen</strong>
      <table class="data-table">
        <thead>
          <tr>
            <th>Daten</th>
            <th>Neu</th>
            <th>Bereits vorhanden</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(label, key) in labels" :key="key">
            <th scope="row">{{ label }}</th>
            <td>{{ summary[key].added }}</td>
            <td>{{ summary[key].existing }}</td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>
<style scoped>
.exchange {
  padding: 1rem;
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 290px), 1fr));
  gap: 1.25rem;
}
h2,
strong {
  font-weight: 650;
}
p {
  color: var(--muted);
  font-size: 0.875rem;
  margin-block: 0.4rem;
}
fieldset {
  display: flex;
  flex-wrap: wrap;
  gap: 0.6rem;
  margin-block: 0.75rem;
}
legend {
  font-size: 0.875rem;
}
a {
  text-decoration: underline;
}
.actions {
  display: flex;
  flex-wrap: wrap;
  gap: 0.6rem;
  align-items: center;
}
.actions input {
  max-width: 100%;
  font-size: 0.85rem;
}
.feedback {
  grid-column: 1/-1;
}
</style>
