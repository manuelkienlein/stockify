<script setup lang="ts">
import { catalogClient, catalogError, type Identifier, type LegacyPrice } from '~/utils/catalog'
import { stockifyApi } from '~/utils/stockify-api'
import type { Asset } from '~/utils/portfolio-data'
const { apiBase } = usePortfolio()
const api = catalogClient(apiBase)
const assets = ref<Asset[]>([])
const openItems = ref<Identifier[]>([])
const legacy = ref<LegacyPrice[]>([])
const issues = reactive({ instruments: '', identifiers: '', prices: '', action: '' })
const loading = ref(false)
const selected = reactive<Record<string,string>>({})
const keyFor = (item: Identifier) => JSON.stringify([item.source,item.brokerId,item.isin,item.name])
async function refresh() {
  loading.value = true
  Object.assign(issues, { instruments: '', identifiers: '', prices: '' })
  await Promise.all([
    stockifyApi(apiBase).catalog().then(rows => { assets.value = rows }).catch(e => { issues.instruments = 'Instrumentenauswahl: ' + catalogError(e) }),
    api<Identifier[]>('/api/v1/catalog/pending-identifiers').then(rows => { openItems.value = rows }).catch(e => { issues.identifiers = 'Zuordnungen: ' + catalogError(e) }),
    api<LegacyPrice[]>('/api/v1/catalog/legacy-prices').then(rows => { legacy.value = rows }).catch(e => { issues.prices = 'Kursfreigaben: ' + catalogError(e) }),
  ])
  loading.value = false
}
async function run(action: () => Promise<unknown>) {
  issues.action = ''
  try { await action(); await refresh() } catch (e) { issues.action = catalogError(e) }
}
onMounted(refresh)
</script>
<template>
  <div class="grid gap-5">
    <header class="view-heading"><h1>Zuordnungen &amp; Freigaben</h1></header>
    <p v-if="loading" role="status">Wird geladen …</p>
    <p v-for="message in Object.values(issues).filter(Boolean)" :key="message" role="alert">{{ message }}</p>
    <UButton v-if="Object.values(issues).some(Boolean)" class="justify-self-start" variant="outline" @click="refresh">Erneut laden</UButton>
    <p v-else-if="!loading && !openItems.length && !legacy.length" class="surface p-4">Keine offenen Zuordnungen oder Kursfreigaben.</p>
    <section v-if="openItems.length" class="surface p-4 grid gap-2">
      <h2>Offene Instrumentenzuordnungen aus Importen</h2>
      <div v-for="item in openItems" :key="keyFor(item)" class="flex flex-wrap gap-2 items-center">
        <span>{{ item.source }} · {{ item.name }} · {{ item.isin || item.brokerId }}</span>
        <select v-model="selected[keyFor(item)]" aria-label="Kataloginstrument"><option v-for="a in assets.filter(a => !item.isin || a.isin === item.isin)" :key="a.id" :value="a.id">{{ a.name }}</option></select>
        <UButton :disabled="!selected[keyFor(item)]" @click="run(() => api('/api/v1/catalog/instruments/' + selected[keyFor(item)] + '/resolve', { method: 'POST', body: item }))">Zuordnen</UButton>
      </div>
    </section>
    <section v-if="legacy.length" class="surface p-4 grid gap-2">
      <h2>Frühere manuelle Kurse freigeben</h2><p>Pro Instrument, Tag und Währung wird der gewählte Wert für alle Depots übernommen.</p>
      <div v-for="row in legacy" :key="row.id">{{ row.instrumentId }} · {{ row.date }} · {{ row.close }} {{ row.currency }}
        <UButton variant="outline" @click="run(() => api('/api/v1/catalog/legacy-prices/' + row.id + '/publish', { method: 'POST' }))">Freigeben</UButton>
      </div>
    </section>
  </div>
</template>
