<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { catalogClient } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { instrumentApi } from '~/features/catalog/api/instruments'
import { importRows, visibleMatches, type MatchFilter } from '~/features/catalog/utils/import-matches'
import type { ImportMatch } from '~/shared/api/generated/stockify'

useSeoMeta({ title: 'Instrumentenzuordnungen | Stockify' })
const apiBase = useApiBase()
const api = catalogClient(apiBase)
const catalog = instrumentApi(apiBase)
const toast = useToast()
const connected = ref(false)
onMounted(async () => {
  try {
    await api('getMarketDataPull', {})
    connected.value = true
  } catch {
    // Mappings remain usable without the optional service.
  }
})
const rows = shallowRef<ReturnType<typeof importRows>>([])
const issue = ref('')
const loading = ref(true)
const saving = ref('')
const busy = computed(() => loading.value || !!saving.value)
const selected = reactive<Record<string, string>>({})
const search = ref('')
const filter = ref<MatchFilter>('all')
const filters = computed(
  () =>
    [
      { value: 'all', label: 'Alle', count: rows.value.length },
      { value: 'open', label: 'Offen', count: rows.value.filter((row) => row.status === 'open').length },
      { value: 'recognized', label: 'Erkannt', count: rows.value.filter((row) => row.status === 'recognized').length },
      { value: 'confirmed', label: 'Zugeordnet', count: rows.value.filter((row) => row.status === 'confirmed').length },
    ] as const,
)
const results = computed(() => visibleMatches(rows.value, filter.value, search.value))

function resetFilters() {
  filter.value = 'all'
  search.value = ''
}

async function refresh() {
  loading.value = true
  issue.value = ''
  try {
    const matches = await api('listImportMatches', {})
    const assets = matches.some((m) => !m.instrumentId)
      ? await catalog.catalog()
      : await catalog.lookup(matches.map((m) => m.instrumentId!))
    rows.value = importRows(matches, assets)
    for (const key of Object.keys(selected)) {
      if (!rows.value.find((row) => row.key === key)?.choices.some((choice) => choice.value === selected[key]))
        delete selected[key]
    }
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    loading.value = false
  }
}

async function assign(matches: ImportMatch[], key: string, manualId?: string) {
  if (busy.value || !matches.length) return
  saving.value = key
  try {
    let count = 1
    if (manualId) {
      await api('createIdentifierMapping', { path: { id: manualId }, body: matches[0]!.identifier })
    } else {
      count = await api('assignImportMatches', { body: matches })
    }
    toast.add({
      title: count === 1 ? '1 Instrument zugeordnet' : count + ' Instrumente zugeordnet',
      description:
        count < matches.length ? 'Geänderte oder nicht mehr eindeutige Treffer wurden übersprungen.' : undefined,
      color: count < matches.length ? 'warning' : 'success',
    })
  } catch (e) {
    toast.add({ title: 'Zuordnung fehlgeschlagen', description: apiError(e), color: 'error' })
  } finally {
    await refresh()
    saving.value = ''
  }
}
onMounted(refresh)
</script>
<template>
  <div class="grid min-w-0 gap-4">
    <header class="view-heading mb-0! flex-wrap">
      <div>
        <h1>Instrumentenzuordnungen</h1>
        <p class="view-subtitle">Vergleiche vorgemerkte Importe aller Depots mit dem Instrumentenkatalog.</p>
      </div>
      <div class="flex flex-wrap gap-2">
        <UButton
          v-if="connected && rows.some((r) => r.status === 'open')"
          :to="{ path: pagePaths.dataSync, query: { tab: 'market-data', pending: '1' } }"
          icon="i-lucide-cloud-download"
          variant="soft"
          >Aus Market Data laden</UButton
        >
        <UButton v-else :to="pagePaths.dataSync" icon="i-lucide-cloud-download" color="neutral" variant="outline"
          >Datenabrufe</UButton
        >
        <UButton
          icon="i-lucide-refresh-cw"
          color="neutral"
          variant="outline"
          :loading="loading && !saving"
          :disabled="busy"
          @click="refresh"
          >Erneut abgleichen</UButton
        >
      </div>
    </header>
    <UAlert v-if="issue" color="error" variant="subtle" icon="i-lucide-circle-alert" :description="issue" />
    <p v-else-if="loading && !rows.length" role="status">Katalog wird abgeglichen …</p>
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
    <template v-else>
      <div class="flex flex-wrap items-center justify-between gap-3">
        <p class="text-sm text-muted max-w-2xl">
          Erkannte Treffer sind bereit zum Buchen. Mit „Automatisch zuordnen“ legst du die sichtbaren Treffer für die
          vorgemerkten Importe fest.
        </p>
        <UButton :to="pagePaths.transactions" variant="outline" trailing-icon="i-lucide-arrow-right"
          >Zu den Transaktionen</UButton
        >
      </div>
      <section class="surface overflow-hidden mapping-list" aria-label="Instrumente aus vorgemerkten Importen">
        <div class="flex flex-wrap items-center justify-between gap-3 p-4">
          <div class="flex flex-wrap items-center gap-3">
            <UInput
              v-model="search"
              type="search"
              icon="i-lucide-search"
              aria-label="Zuordnungen durchsuchen"
              placeholder="Name, ISIN oder Kürzel"
              class="w-full sm:w-60"
            />
            <div class="choice-bar" role="group" aria-label="Nach Status filtern">
              <button
                v-for="tab in filters"
                :key="tab.value"
                type="button"
                :aria-pressed="filter === tab.value"
                @click="filter = tab.value"
              >
                {{ tab.label }} <span class="ml-1 tabular-nums">{{ tab.count }}</span>
              </button>
            </div>
          </div>
          <UButton
            icon="i-lucide-wand-sparkles"
            :disabled="busy || !results.automatic.length"
            :loading="saving === 'bulk'"
            @click="assign(results.automatic, 'bulk')"
            >Automatisch zuordnen ({{ results.automatic.length }})</UButton
          >
        </div>
        <table v-if="results.visible.length" class="data-table">
          <thead>
            <tr>
              <th scope="col">Import</th>
              <th scope="col">ISIN / Broker-ID</th>
              <th scope="col">Kataloginstrument</th>
              <th scope="col">Status</th>
              <th scope="col" class="text-right!">Aktion</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="{ item, key, match, choices, source, target, status } in results.visible" :key="key">
              <td>
                <div class="font-semibold">{{ item.name }}</div>
                <div class="text-xs text-muted">{{ source }}</div>
              </td>
              <td class="font-mono text-xs">{{ item.isin || item.brokerId }}</td>
              <td data-label="Kataloginstrument">
                <template v-if="target">
                  <NuxtLink :to="pagePaths.editInstrument(target.id)" class="font-medium hover:underline">{{
                    target.name
                  }}</NuxtLink>
                  <div class="text-xs text-muted">{{ target.symbol }} · {{ target.currency }}</div>
                </template>
                <span v-else-if="match.instrumentId" class="text-muted">Katalog erneut abgleichen</span>
                <USelectMenu
                  v-else-if="choices.length"
                  v-model="selected[key]"
                  :items="choices"
                  :virtualize="choices.length > 100"
                  value-key="value"
                  placeholder="Instrument wählen"
                  :aria-label="'Kataloginstrument für ' + item.name"
                  class="w-full"
                  :disabled="busy"
                />
                <span v-else class="text-muted">{{
                  item.isin ? 'ISIN fehlt im Katalog' : 'Kein Instrument im Katalog'
                }}</span>
              </td>
              <td>
                <UBadge v-if="status === 'confirmed'" color="success" variant="subtle" icon="i-lucide-check"
                  >Zugeordnet</UBadge
                >
                <UBadge v-else-if="status === 'recognized'" color="info" variant="subtle">Erkannt</UBadge>
                <UBadge v-else color="warning" variant="subtle">Offen</UBadge>
              </td>
              <td :class="{ 'no-action': status === 'confirmed' }">
                <div class="flex flex-wrap justify-end items-center gap-2">
                  <UButton
                    v-if="status === 'recognized' && target"
                    size="sm"
                    variant="soft"
                    icon="i-lucide-wand-sparkles"
                    :aria-label="item.name + ' automatisch zuordnen'"
                    :disabled="busy"
                    :loading="saving === key"
                    @click="assign([match], key)"
                    >Zuordnen</UButton
                  >
                  <template v-else-if="status === 'open'">
                    <UButton
                      v-if="choices.length"
                      size="sm"
                      :disabled="!selected[key] || busy"
                      :loading="saving === key"
                      :aria-label="item.name + ' zuordnen'"
                      @click="assign([match], key, selected[key])"
                      >Zuordnen</UButton
                    >
                    <UButton
                      v-if="!item.isin || !choices.length"
                      size="sm"
                      color="neutral"
                      variant="outline"
                      icon="i-lucide-plus"
                      :disabled="busy"
                      :to="{
                        path: pagePaths.newInstrument,
                        query: { from: 'mapping', name: item.name, isin: item.isin || undefined },
                      }"
                      >Anlegen</UButton
                    >
                  </template>
                  <span v-else class="text-muted">–</span>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
        <div v-else class="empty-state">
          Keine Treffer für diesen Filter.
          <UButton variant="link" @click="resetFilters">Filter zurücksetzen</UButton>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.mapping-list {
  container-type: inline-size;
}
.data-table {
  table-layout: fixed;
}
th:nth-child(1) {
  width: 23%;
}
th:nth-child(2) {
  width: 16%;
}
th:nth-child(4) {
  width: 9rem;
}
th:nth-child(5) {
  width: 9rem;
}
td {
  overflow-wrap: anywhere;
}
@container (max-width: 52rem) {
  .data-table,
  tbody {
    display: block;
  }
  thead {
    position: absolute;
    clip-path: inset(50%);
  }
  tr {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    align-items: center;
    gap: 0.4rem 0.75rem;
    padding: 1rem;
    border-top: 1px solid var(--line);
  }
  .data-table td {
    padding: 0;
    border: 0;
  }
  td:nth-child(4) {
    grid-area: 1 / 2;
  }
  td:nth-child(2),
  td:nth-child(3),
  td:nth-child(5) {
    grid-column: 1 / -1;
  }
  td:nth-child(3)::before {
    content: attr(data-label);
    display: block;
    font-size: 0.75rem;
    color: var(--muted);
    margin-block: 0.25rem;
  }
  .no-action {
    display: none;
  }
}
</style>
