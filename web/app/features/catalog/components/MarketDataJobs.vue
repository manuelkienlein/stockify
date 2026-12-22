<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import type { RemoteJob, ProviderRequest } from '~/shared/api/generated/stockify'
const api = catalogClient(useApiBase())
const toast = useToast()
const show = ref(false)
const jobs = shallowRef<RemoteJob[]>([])
const issue = ref('')
const busy = ref(false)
const modes = [
  { label: 'Kurse · EODHD', value: 'prices:eodhd' },
  { label: 'Wechselkurse · EZB', value: 'fx:ecb' },
  { label: 'Finanzberichte · SEC', value: 'fundamentals:sec' },
  { label: 'Finanzberichte · EODHD', value: 'fundamentals:eodhd' },
  { label: 'Stammdaten · SEC', value: 'metadata:sec' },
  { label: 'Stammdaten · EODHD', value: 'metadata:eodhd' },
]
const mode = ref(modes[0]!.value)
const target = ref('')
const from = ref('')
const to = ref('')
function toggleDialog(open: boolean) {
  if (busy.value) return
  show.value = open
  issue.value = ''
}
async function run(work: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  issue.value = ''
  try {
    await work()
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    busy.value = false
  }
}
async function refreshJobs() {
  jobs.value = await api('listRemoteJobs', {})
}
onMounted(() => run(refreshJobs))
watch(mode, () => {
  target.value = ''
  from.value = ''
  to.value = ''
})
function startJob() {
  const [dataset, provider] = mode.value.split(':')
  const body: ProviderRequest = { dataset: dataset!, provider }
  if (dataset === 'prices' || dataset === 'fx') {
    body.from = from.value
    body.to = to.value
    if (dataset === 'prices') body.symbol = target.value.trim().toUpperCase()
  } else body.isin = target.value.trim().toUpperCase()
  if (
    !window.confirm(
      'Abruf in Market Data für ' +
        (target.value.trim() || 'alle passenden Einträge') +
        ' starten? Dabei kann Anbieterkontingent verbraucht werden.',
    )
  )
    return
  run(async () => {
    const id = await api('startRemoteJob', { body })
    toast.add({ title: 'Auftrag #' + id + ' vorgemerkt', color: 'success' })
    show.value = false
    await refreshJobs()
  })
}
</script>
<template>
  <div class="flex gap-2 justify-between items-center flex-wrap p-3">
    <h2 class="text-sm font-semibold">Letzte Aufträge</h2>
    <UButton
      size="sm"
      class="ml-auto"
      color="neutral"
      variant="ghost"
      icon="i-lucide-refresh-cw"
      :loading="busy && !show"
      @click="run(refreshJobs)"
      >Aktualisieren</UButton
    >
    <UButton icon="i-lucide-plus" :disabled="busy" @click="toggleDialog(true)">Neuer Auftrag</UButton>
  </div>
  <UAlert v-if="issue && !show" :description="issue" role="alert" color="error" />
  <p v-if="!jobs.length" class="empty-state" role="status">
    {{ busy ? 'Aufträge werden geladen …' : 'Noch keine Aufträge' }}
  </p>
  <div v-else class="overflow-x-auto">
    <table class="data-table">
      <thead>
        <tr>
          <th>Auftrag</th>
          <th>Abruf</th>
          <th>Status</th>
          <th>Gespeichert</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="job in jobs" :key="job.id">
          <td>#{{ job.id }} · {{ new Date(job.createdAt).toLocaleString('de-DE') }}</td>
          <td>
            {{
              modes.find((m) => m.value === job.request.dataset + ':' + job.request.provider)?.label ||
              job.request.dataset
            }}
            {{ job.request.symbol || job.request.isin }}
          </td>
          <td>{{ job.status }}</td>
          <td>{{ job.rowsWritten }}</td>
        </tr>
      </tbody>
    </table>
  </div>

  <UModal
    :open="show"
    @update:open="toggleDialog"
    :dismissible="!busy"
    :close="!busy"
    title="Neuer Auftrag"
    description="Der Abruf läuft im gemeinsamen Dienst und kann Anbieterkontingent verbrauchen."
  >
    <template #body>
      <form class="fields" id="market-job" @submit.prevent="startJob">
        <UFormField label="Anbieterabruf"><USelect v-model="mode" :items="modes" /></UFormField>
        <UFormField v-if="mode !== 'fx:ecb'" :label="mode === 'prices:eodhd' ? 'EODHD-Symbol' : 'ISIN'"
          ><UInput v-model.trim="target" placeholder="Leer lassen für alle"
        /></UFormField>
        <template v-if="mode === 'prices:eodhd' || mode === 'fx:ecb'">
          <UFormField label="Von"><UInput v-model="from" type="date" :required="!!to" /></UFormField>
          <UFormField label="Bis"><UInput v-model="to" type="date" :min="from" /></UFormField>
        </template>

        <UAlert v-if="issue" color="error" :description="issue" role="alert" />
      </form>
    </template>
    <template #footer
      ><div class="flex gap-2 justify-end w-full">
        <UButton variant="outline" color="neutral" :disabled="busy" @click="toggleDialog(false)">Abbrechen</UButton>
        <UButton type="submit" form="market-job" :loading="busy" icon="i-lucide-play">Auftrag starten</UButton>
      </div></template
    >
  </UModal>
</template>
<style scoped>
.fields {
  display: grid;
  gap: 1rem;
}
.fields :deep([data-slot='root']) {
  width: 100%;
}
</style>
