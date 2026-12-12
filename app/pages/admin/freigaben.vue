<script setup lang="ts">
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
    api<Identifier[]>('/api/v1/catalog/pending-identifiers')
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
        <select v-model="selected[keyFor(item)]" aria-label="Kataloginstrument">
          <option v-for="a in assets.filter((a) => !item.isin || a.isin === item.isin)" :key="a.id" :value="a.id">
            {{ a.name }}
          </option>
        </select>
        <UButton
          :disabled="!selected[keyFor(item)]"
          @click="
            run(() =>
              api('/api/v1/catalog/instruments/' + selected[keyFor(item)] + '/resolve', { method: 'POST', body: item }),
            )
          "
          >Zuordnen</UButton
        >
      </div>
    </section>
  </div>
</template>
