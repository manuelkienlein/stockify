<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import { sourceLabel } from '~/features/catalog/utils/sync-source'
import { apiError } from '~/shared/api/http'
import type { BatchRun, Mode, SyncJobSummary } from '~/shared/api/generated/stockify'

const props = defineProps<{ latest: BatchRun; labels: Record<Mode, string> }>()
const dateTime = new Intl.DateTimeFormat('de-DE', { dateStyle: 'short', timeStyle: 'short' })
const states = { RUNNING: 'Läuft', FINISHED: 'Beendet', STOPPED: 'Gestoppt' }
const api = catalogClient(useApiBase())
const open = ref(false)
const history = shallowRef<SyncJobSummary[]>([])
const loading = ref(false)
const issue = ref('')

watch([open, () => props.latest.id, () => props.latest.state], async ([expanded], _, onCleanup) => {
  if (!expanded) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  issue.value = ''
  loading.value = true
  try {
    history.value = await api('listMarketDataRuns', { query: { limit: 10 }, signal: controller.signal })
  } catch (error) {
    if (!controller.signal.aborted) issue.value = apiError(error)
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
})

const rows = computed(() =>
  history.value.map((row) =>
    row.id === props.latest.id
      ? {
          ...row,
          completed: props.latest.outcomes.length,
          failed: props.latest.outcomes.filter((result) => result.state === 'FAILED').length,
          state: props.latest.state,
        }
      : row,
  ),
)
</script>

<template>
  <details class="surface min-w-0" @toggle="open = ($event.target as HTMLDetailsElement).open">
    <summary class="cursor-pointer px-4 py-3 text-sm font-semibold">Letzte Abrufe</summary>
    <p v-if="issue" class="px-4 pb-3 text-sm text-error" role="alert">{{ issue }}</p>
    <p v-else-if="loading" class="px-4 pb-3 text-sm text-muted" role="status">Verlauf wird geladen …</p>
    <div v-else class="overflow-auto">
      <table class="data-table text-left" aria-label="Die letzten zehn Sammelabrufe">
        <thead>
          <tr>
            <th>Beginn</th>
            <th>Quelle</th>
            <th>Auslöser</th>
            <th>Status</th>
            <th>Bearbeitet</th>
            <th>Fehler</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in rows" :key="row.id">
            <td>
              <time :datetime="row.startedAt">{{ dateTime.format(new Date(row.startedAt)) }}</time>
            </td>
            <td>{{ sourceLabel(row.source, row.mode) }} · {{ labels[row.mode] }}</td>
            <td>{{ row.scheduled ? 'Zeitplan' : 'Manuell' }}</td>
            <td>{{ states[row.state] }}</td>
            <td>{{ row.completed }} von {{ row.total }}</td>
            <td :class="{ 'text-error': row.failed }">{{ row.failed }}</td>
          </tr>
        </tbody>
      </table>
    </div>
  </details>
</template>
