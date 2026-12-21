<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { catalogClient, type Identifier } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { instrumentApi } from '~/features/catalog/api/instruments'
import type { Asset } from '~/shared/domain/portfolio-data'

const apiBase = useApiBase()
const api = catalogClient(apiBase)
const assets = shallowRef<Asset[]>([])
const openItems = ref<Identifier[]>([])
const issue = ref('')
const loading = ref(true)
const saving = ref('')
const selected = reactive<Record<string, string>>({})
const keyFor = (item: Identifier) => JSON.stringify([item.source, item.brokerId, item.isin, item.name])
const options = computed(() =>
  assets.value.map((asset) => ({
    value: asset.id,
    label: asset.name + ' · ' + (asset.isin || asset.symbol || asset.id),
    isin: asset.isin,
  })),
)
const rows = computed(() =>
  openItems.value.map((item) => ({
    item,
    key: keyFor(item),
    choices: item.isin ? options.value.filter((option) => option.isin === item.isin) : options.value,
  })),
)

async function refresh() {
  loading.value = true
  issue.value = ''
  try {
    openItems.value = await api('listPendingIdentifiers', {})
    assets.value = openItems.value.length ? await instrumentApi(apiBase).catalog() : []
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    loading.value = false
  }
}

async function assign(item: Identifier) {
  const key = keyFor(item)
  const id = selected[key]
  if (!id || saving.value || loading.value) return
  saving.value = key
  try {
    await api('createIdentifierMapping', { path: { id }, body: item })
    delete selected[key]
    await refresh()
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    saving.value = ''
  }
}
onMounted(refresh)
</script>
<template>
  <div class="grid gap-5">
    <header class="view-heading">
      <div>
        <h1>Instrumentenzuordnungen</h1>
        <p class="view-subtitle">Stockify ordnet Wertpapiere mit gleicher ISIN automatisch zu.</p>
      </div>
      <UButton
        icon="i-lucide-refresh-cw"
        color="neutral"
        variant="outline"
        :loading="loading"
        :disabled="loading || !!saving"
        @click="refresh"
      >
        Erneut abgleichen
      </UButton>
    </header>
    <UAlert v-if="issue" color="error" variant="subtle" icon="i-lucide-circle-alert" :description="issue" />
    <p v-else-if="loading" role="status">Katalog wird abgeglichen …</p>
    <section v-else-if="!rows.length" class="surface p-5 flex flex-wrap items-center gap-4">
      <UIcon name="i-lucide-circle-check" class="size-6 text-positive" />
      <div class="grow">
        <h2>Keine offenen Zuordnungen</h2>
        <p class="text-sm text-muted">
          Vorgemerkte Buchungen kannst du im jeweiligen Depot unter Transaktionen übernehmen.
        </p>
      </div>
      <UButton :to="pagePaths.transactions" trailing-icon="i-lucide-arrow-right">Zu den Transaktionen</UButton>
    </section>
    <section v-else class="surface divide-y divide-default">
      <div class="p-4 flex flex-wrap items-center gap-3">
        <div class="grow">
          <h2>{{ rows.length }} {{ rows.length === 1 ? 'offene Zuordnung' : 'offene Zuordnungen' }}</h2>
          <p class="text-sm text-muted">
            Fehlende Instrumente kannst du aus Market Data übernehmen oder einzeln anlegen.
          </p>
        </div>
        <UButton :to="pagePaths.dataSync" icon="i-lucide-cloud-download" color="neutral" variant="outline"
          >Datenabrufe</UButton
        >
      </div>
      <div v-for="{ item, key, choices } in rows" :key="key" class="p-4 flex flex-wrap gap-3 items-center">
        <div class="grow min-w-0 wrap-anywhere">
          <strong>{{ item.name }}</strong>
          <p class="text-sm text-muted">
            {{ item.source === 'TRADE_REPUBLIC' ? 'Trade Republic' : item.source }} · {{ item.isin || item.brokerId }}
          </p>
        </div>
        <template v-if="choices.length">
          <USelectMenu
            v-model="selected[key]"
            :items="choices"
            value-key="value"
            placeholder="Instrument wählen"
            :aria-label="'Kataloginstrument für ' + item.name"
            class="w-full sm:w-72"
            :disabled="!!saving"
          />
          <UButton :disabled="!selected[key] || !!saving" :loading="saving === key" @click="assign(item)"
            >Zuordnen</UButton
          >
        </template>
        <span v-else class="text-sm text-muted">{{
          item.isin ? 'ISIN fehlt im Katalog' : 'Kein Instrument im Katalog'
        }}</span>
        <UButton
          v-if="!item.isin || !choices.length"
          variant="outline"
          :disabled="!!saving"
          :to="{
            path: pagePaths.newInstrument,
            query: { from: 'mapping', name: item.name, isin: item.isin || undefined },
          }"
        >
          Instrument anlegen
        </UButton>
      </div>
    </section>
  </div>
</template>
