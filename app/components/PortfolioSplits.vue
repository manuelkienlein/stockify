<script setup lang="ts">
import { catalogClient, catalogError } from '~/utils/catalog'
import { longDate } from '~/utils/format'

interface Split {
  actionId: string
  instrumentId: string
  exDate: string
  oldUnits: number
  newUnits: number
  source: string
  beforeUnits: string
  afterUnits: string
  state: 'AVAILABLE' | 'APPLIED' | 'BOOKED' | 'REVIEW' | 'UPCOMING' | 'WAITING'
}

const { user } = useAuth()
const { apiBase, assets, backendRevision, refreshBackend } = usePortfolio()
const api = catalogClient(apiBase)
const portfolio = computed(() => user.value?.portfolioId)
const path = computed(() => '/api/v1/portfolios/' + encodeURIComponent(portfolio.value ?? '') + '/corporate-actions')
const splits = ref<Split[]>([])
const pending = ref('')
const error = ref('')
const toast = useToast()
const names = computed(() => new Map(assets.value.map(asset => [asset.id, asset.name])))

async function load() {
  const requestPath = path.value
  splits.value = []
  error.value = ''
  if (!portfolio.value) return
  try {
    const rows = await api<Split[]>(requestPath)
    if (path.value === requestPath) splits.value = rows.filter(row => row.state !== 'BOOKED' && row.state !== 'APPLIED')
  } catch (e) {
    if (path.value === requestPath) error.value = catalogError(e)
  }
}
watch([portfolio, backendRevision], load)
onMounted(load)

async function apply(row: Split) {
  if (pending.value) return
  pending.value = row.actionId
  error.value = ''
  try {
    await api(path.value + '/' + row.actionId + '/apply', { method: 'POST', body: { expectedUnits: row.beforeUnits } })
    toast.add({ title: 'Split gebucht', color: 'success' })
    await refreshBackend()
  } catch (e) {
    await load()
    error.value = catalogError(e)
  } finally {
    pending.value = ''
  }
}
</script>

<template>
  <section v-if="splits.length || error" class="surface split-panel">
    <h2>Kapitalmaßnahmen</h2>
    <UAlert v-if="error" :description="error" color="error" variant="subtle" />
    <article v-for="row in splits" :key="row.actionId">
      <div>
        <strong>{{ names.get(row.instrumentId) ?? row.instrumentId }} · {{ row.newUnits }} für {{ row.oldUnits }}</strong>
        <p>Ex-Tag {{ longDate(row.exDate) }} · {{ row.source }}</p>
        <p v-if="row.state === 'REVIEW'">Bestand oder Bruchstücke prüfen. Bitte die tatsächliche Stückzahländerung vom Broker importieren.</p>
        <p v-else-if="row.state === 'WAITING'">Zuerst den früheren Split prüfen. Danach wird der Bestand neu berechnet.</p>
        <p v-else>{{ row.beforeUnits }} → {{ row.afterUnits }} Stück zu Tagesbeginn</p>
      </div>
      <UButton v-if="row.state === 'AVAILABLE'" label="Split buchen" :loading="pending === row.actionId" :disabled="!!pending" @click="apply(row)" />
      <UBadge v-else color="neutral" variant="subtle">{{ row.state === 'UPCOMING' ? 'Angekündigt' : 'Prüfung erforderlich' }}</UBadge>
    </article>
  </section>
</template>

<style scoped>
.split-panel { display: grid; gap: .75rem; padding: 1.15rem; }
h2 { font-size: 1rem; font-weight: 650; }
article { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: .75rem; font-size: .9rem; }
p { color: var(--muted); font-variant-numeric: tabular-nums; }
</style>
