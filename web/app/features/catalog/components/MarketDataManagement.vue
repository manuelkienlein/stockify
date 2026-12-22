<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import { kinds } from '~/features/catalog/utils/market-selection'
import { apiError } from '~/shared/api/http'
import type { RemoteCurrency, RemoteInstrument, RemoteOrganization } from '~/shared/api/generated/stockify'

const props = defineProps<{ instruments: RemoteInstrument[]; currencies: RemoteCurrency[]; revision: number }>()
const emit = defineEmits<{ changed: [] }>()
const api = catalogClient(useApiBase())
const tab = ref<'instruments' | 'organizations' | 'jobs'>('instruments')
const companies = shallowRef<RemoteOrganization[]>([])
const loading = ref(false)
const issue = ref('')
const search = ref('')
const kind = ref('all')
const page = ref(1)
const pageSize = 25
const editor = shallowRef<{ item?: RemoteInstrument | RemoteOrganization }>()
const tabs = computed(
  () =>
    [
      { key: 'instruments', label: 'Instrumente', count: props.instruments.length },
      { key: 'organizations', label: 'Unternehmen', count: companies.value.length },
      { key: 'jobs', label: 'Sync-Jobs' },
    ] as const,
)
const types = [
  { label: 'Alle Typen', value: 'all' },
  ...Object.entries(kinds).map(([value, label]) => ({ label, value })),
]
const securities = computed(() => tab.value === 'instruments')
const filtered = computed(() => {
  const term = search.value.trim().toLowerCase()
  const items: (RemoteInstrument | RemoteOrganization)[] = securities.value ? props.instruments : companies.value
  return items.filter((item) => {
    if ('key' in item && kind.value !== 'all' && item.kind !== kind.value) return false
    const values =
      'key' in item
        ? [item.name, item.key, item.symbol, item.currency]
        : [item.name, item.secCik, item.countryCode, item.industryName]
    return !term || values.some((value) => value?.toLowerCase().includes(term))
  })
})
const visible = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize))
watch(tab, () => {
  search.value = ''
  kind.value = 'all'
})
watch([search, kind, tab], () => {
  page.value = 1
})
watch(filtered, (items) => {
  page.value = Math.max(1, Math.min(page.value, Math.ceil(items.length / pageSize)))
})
let request: AbortController | undefined
async function loadCompanies() {
  request?.abort()
  const current = new AbortController()
  request = current
  issue.value = ''
  loading.value = true
  try {
    const data = await api('listRemoteOrganizations', { signal: current.signal })
    if (!current.signal.aborted) companies.value = data
  } catch (e) {
    if (!current.signal.aborted) issue.value = apiError(e)
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}
watch(() => props.revision, loadCompanies, { immediate: true })
onBeforeUnmount(() => request?.abort())
function changed() {
  if (!securities.value) void loadCompanies()
  emit('changed')
}
</script>
<template>
  <section class="surface min-w-0 overflow-hidden">
    <div class="flex flex-wrap gap-x-6 items-center px-4 border-b border-default">
      <nav class="flex gap-4 sm:gap-6 overflow-x-auto" aria-label="Dienst verwalten">
        <button
          v-for="item in tabs"
          :key="item.key"
          :aria-pressed="tab === item.key"
          class="section-tab"
          @click="tab = item.key"
        >
          {{ item.label }}
          <span
            v-if="'count' in item && (item.key === 'instruments' || (!loading && !issue))"
            class="text-xs tabular-nums"
            >{{ item.count }}</span
          >
        </button>
      </nav>
      <span class="ml-auto hidden lg:inline-flex gap-1.5 items-center text-xs text-muted"
        ><UIcon name="i-lucide-globe" />Gemeinsamer Dienst</span
      >
    </div>
    <MarketDataJobs v-if="tab === 'jobs'" />
    <template v-else>
      <div class="flex flex-wrap items-center gap-2 p-3 sm:px-4">
        <UInput
          v-model="search"
          type="search"
          icon="i-lucide-search"
          class="w-full sm:w-72"
          :aria-label="securities ? 'Instrumente durchsuchen' : 'Unternehmen durchsuchen'"
          :placeholder="securities ? 'Name, ISIN oder Symbol' : 'Name, Branche oder SEC-CIK'"
        />
        <USelect v-if="securities" v-model="kind" :items="types" aria-label="Instrumententyp" />
        <UButton class="ml-auto" icon="i-lucide-plus" @click="editor = {}">{{
          securities ? 'Neues Instrument' : 'Neues Unternehmen'
        }}</UButton>
      </div>
      <UAlert
        v-if="issue"
        color="error"
        variant="subtle"
        :description="issue"
        :actions="[{ label: 'Unternehmen neu laden', onClick: loadCompanies }]"
      />
      <div v-if="visible.length" class="overflow-x-auto">
        <table
          class="data-table directory"
          :aria-label="securities ? 'Instrumente in Market Data' : 'Unternehmen in Market Data'"
        >
          <thead>
            <tr>
              <th>{{ securities ? 'Instrument' : 'Unternehmen' }}</th>
              <th class="hidden sm:table-cell">{{ securities ? 'Typ' : 'Branche' }}</th>
              <th class="hidden md:table-cell">{{ securities ? 'Symbol' : 'SEC-CIK' }}</th>
              <th class="hidden sm:table-cell">{{ securities ? 'Währung' : 'Land' }}</th>
              <th class="text-right!">Aktion</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in visible" :key="row.id">
              <td>
                <button
                  class="block text-left font-semibold hover:text-primary wrap-anywhere"
                  @click="editor = { item: row }"
                >
                  {{ row.name }}
                </button>
                <template v-if="'key' in row">
                  <span class="text-xs text-muted"
                    >{{ row.key.replace(/^crypto:/, '')
                    }}<span class="sm:hidden"> · {{ kinds[row.kind] || row.kind }} {{ row.currency }}</span></span
                  >
                  <span v-if="!row.currency" class="ml-2 text-xs text-warning">Währung fehlt</span>
                </template>
                <span v-else class="text-xs text-muted md:hidden">{{ row.secCik || row.industryName }}</span>
              </td>
              <template v-if="'key' in row">
                <td class="hidden sm:table-cell">{{ kinds[row.kind] || row.kind }}</td>
                <td class="hidden md:table-cell">{{ row.symbol || '–' }}</td>
                <td class="hidden sm:table-cell">{{ row.currency || '–' }}</td>
              </template>
              <template v-else>
                <td class="hidden sm:table-cell">{{ row.industryName || '–' }}</td>
                <td class="hidden md:table-cell">{{ row.secCik || '–' }}</td>
                <td class="hidden sm:table-cell">{{ row.countryCode || '–' }}</td>
              </template>
              <td class="text-right">
                <UButton
                  icon="i-lucide-pencil"
                  variant="ghost"
                  color="neutral"
                  size="sm"
                  :aria-label="row.name + ' bearbeiten'"
                  @click="editor = { item: row }"
                  ><span class="hidden sm:inline">Bearbeiten</span></UButton
                >
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="empty-state" role="status">
        {{
          !securities && loading
            ? 'Unternehmen werden geladen …'
            : search || kind !== 'all'
              ? 'Keine passenden Einträge gefunden.'
              : 'Noch keine Einträge vorhanden.'
        }}
      </p>
      <div
        v-if="filtered.length > pageSize || search || kind !== 'all'"
        class="flex gap-2 flex-wrap justify-between items-center px-4 py-2 text-sm text-muted border-t border-default"
      >
        {{ filtered.length }} Treffer
        <UPagination
          v-if="filtered.length > pageSize"
          v-model:page="page"
          :items-per-page="pageSize"
          :total="filtered.length"
          :sibling-count="1"
          size="sm"
        />
      </div>
      <MarketDataEditor
        v-if="editor"
        :item="editor.item"
        :security="securities"
        :companies="companies"
        :currencies="currencies"
        @close="editor = undefined"
        @changed="changed"
      />
    </template>
  </section>
</template>
<style scoped>
.section-tab {
  display: inline-flex;
  gap: 0.4rem;
  align-items: center;
  white-space: nowrap;
  padding: 0.9rem 0;
  border-bottom: 2px solid transparent;
  color: var(--muted);
  font-size: 0.875rem;
  font-weight: 600;
}
.section-tab[aria-pressed='true'],
.section-tab:hover {
  color: var(--primary);
}
.section-tab[aria-pressed='true'] {
  border-color: currentColor;
}
.directory td {
  padding-block: 0.55rem;
}
.directory td:first-child {
  width: 40%;
}
@media (max-width: 639px) {
  .directory td:first-child {
    width: auto;
  }
}
</style>
