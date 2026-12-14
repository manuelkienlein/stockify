<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { catalogClient, type Identifier } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { instrumentApi } from '~/features/catalog/api/instruments'
import type { Asset } from '~/shared/domain/portfolio-data'
const apiBase = useApiBase()
const api = catalogClient(apiBase)
const assets = ref<Asset[]>([])
const openItems = ref<Identifier[]>([])
const issues = reactive({ instruments: '', identifiers: '', action: '' })
const loading = ref(false)
const matches = (item: Identifier) => assets.value.filter((a) => !item.isin || a.isin === item.isin)
const selected = reactive<Record<string, string>>({})
const keyFor = (item: Identifier) => JSON.stringify([item.source, item.brokerId, item.isin, item.name])
async function refresh() {
  loading.value = true
  Object.assign(issues, { instruments: '', identifiers: '', prices: '' })
  await Promise.all([
    instrumentApi(apiBase)
      .catalog()
      .then((rows) => {
        assets.value = rows
      })
      .catch((e) => {
        issues.instruments = 'Instrumentenauswahl: ' + apiError(e)
      }),
    api('listPendingIdentifiers', {})
      .then((rows) => {
        openItems.value = rows
      })
      .catch((e) => {
        issues.identifiers = 'Zuordnungen: ' + apiError(e)
      }),
  ])
  loading.value = false
}
async function run(action: () => Promise<unknown>) {
  issues.action = ''
  try {
    await action()
    await refresh()
  } catch (e) {
    issues.action = apiError(e)
  }
}
onMounted(refresh)
</script>
<template>
  <div class="grid gap-5">
    <header class="view-heading"><h1>Instrumentenzuordnungen</h1></header>
    <p v-if="loading" role="status">Wird geladen …</p>
    <p v-for="message in Object.values(issues).filter(Boolean)" :key="message" role="alert">{{ message }}</p>
    <UButton v-if="Object.values(issues).some(Boolean)" class="justify-self-start" variant="outline" @click="refresh"
      >Erneut laden</UButton
    >
    <p v-else-if="!loading && !openItems.length" class="surface p-4">Keine offenen Zuordnungen.</p>
    <section v-if="openItems.length" class="surface p-4 grid gap-2">
      <h2>Offene Instrumentenzuordnungen aus Importen</h2>
      <div v-for="item in openItems" :key="keyFor(item)" class="flex flex-wrap gap-2 items-center">
        <span>{{ item.source }} · {{ item.name }} · {{ item.isin || item.brokerId }}</span>
        <template v-if="matches(item).length">
          <select
            v-model="selected[keyFor(item)]"
            class="max-w-full"
            :aria-label="'Kataloginstrument für ' + item.name"
          >
            <option :value="undefined" disabled>Instrument wählen</option>
            <option v-for="a in matches(item)" :key="a.id" :value="a.id">
              {{ a.name }} · {{ a.isin || a.symbol || a.id }}
            </option>
          </select>
          <UButton
            :disabled="!selected[keyFor(item)]"
            @click="run(() => api('createIdentifierMapping', { path: { id: selected[keyFor(item)]! }, body: item }))"
            >Zuordnen</UButton
          >
        </template>
        <span v-else-if="!loading && !issues.instruments">Kein passendes Instrument im Katalog.</span>
        <UButton
          v-if="!loading && !issues.instruments && (!item.isin || !matches(item).length)"
          variant="outline"
          :to="{
            path: pagePaths.newInstrument,
            query: { from: 'mapping', name: item.name, isin: item.isin || undefined },
          }"
          >Instrument anlegen</UButton
        >
      </div>
    </section>
  </div>
</template>
