<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import { kinds } from '~/features/catalog/utils/market-selection'
import { companyCountry, quoteText } from '~/features/catalog/utils/market-management'
import { longDate } from '~/shared/utils/format'
import { apiError } from '~/shared/api/http'
import type { RemoteCurrency, RemoteInstrument, RemoteOrganization } from '~/shared/api/generated/stockify'

const props = defineProps<{ instruments: RemoteInstrument[]; currencies: RemoteCurrency[]; revision: number }>()
const emit = defineEmits<{ changed: [] }>()
const api = catalogClient(useApiBase())
const toast = useToast()
const job = shallowRef<RemoteInstrument>()
const companyFilter = ref<number>()
const syncTime = new Intl.DateTimeFormat('de-DE', { dateStyle: 'medium', timeStyle: 'short' })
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
const companyNames = computed(() => new Map(companies.value.map((row) => [row.id, row.name])))
const companyRows = computed(() => {
  const counts = new Map<number, number>()
  for (const { organizationId } of props.instruments) {
    if (organizationId) counts.set(organizationId, (counts.get(organizationId) ?? 0) + 1)
  }
  // Older services send neither organization IDs nor feed counts.
  const hasLinks = props.instruments.every((row) => row.activeFeeds != null)
  return companies.value.map((row) => ({
    ...row,
    count: hasLinks ? (counts.get(row.id) ?? 0) : undefined,
    country: companyCountry(row.countryCode),
  }))
})
function showInstruments(id: number) {
  companyFilter.value = id
  tab.value = 'instruments'
}
function jobStarted(id: number) {
  job.value = undefined
  toast.add({
    title: 'Kursabruf #' + id + ' vorgemerkt',
    color: 'success',
    actions: [
      {
        label: 'Sync-Jobs öffnen',
        onClick: () => {
          tab.value = 'jobs'
        },
      },
    ],
  })
}
function quoteDetails(item: RemoteInstrument) {
  const q = item.latestQuote
  if (!q) return ''
  return (
    (q.source === 'MANUAL' ? 'Manuell' : q.source) +
    ' · ' +
    q.exchange +
    ' · Schlusskurs gespeichert am ' +
    syncTime.format(new Date(q.updatedAt))
  )
}
const filtered = computed(() => {
  const term = search.value.trim().toLowerCase()
  const items: (RemoteInstrument | (typeof companyRows.value)[number])[] = securities.value
    ? props.instruments
    : companyRows.value
  return items.filter((item) => {
    if ('key' in item && companyFilter.value && item.organizationId !== companyFilter.value) return false
    if ('key' in item && kind.value !== 'all' && item.kind !== kind.value) return false
    const values =
      'key' in item
        ? [
            item.name,
            item.key,
            item.wkn,
            item.symbol,
            item.currency,
            item.exchange,
            item.latestQuote?.source,
            companyNames.value.get(item.organizationId ?? 0),
          ]
        : [item.name, item.country, item.countryCode, item.industryName, item.secCik, item.website]
    return !term || values.some((value) => value?.toLowerCase().includes(term))
  })
})
const visible = computed(() => filtered.value.slice((page.value - 1) * pageSize, page.value * pageSize))
watch(tab, (_, previous) => {
  if (previous === 'jobs') {
    emit('changed')
    void loadCompanies()
  }
  if (!securities.value) companyFilter.value = undefined
  search.value = ''
  kind.value = 'all'
})
watch([search, kind, tab, companyFilter], () => {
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
          :placeholder="securities ? 'Name, ISIN, WKN oder Symbol' : 'Name, Land oder Branche'"
        />
        <USelect v-if="securities" v-model="kind" :items="types" aria-label="Instrumententyp" />
        <UButton
          v-if="securities && companyFilter"
          size="sm"
          variant="soft"
          trailing-icon="i-lucide-x"
          :aria-label="'Filter für ' + companyNames.get(companyFilter) + ' entfernen'"
          @click="companyFilter = undefined"
          >{{ companyNames.get(companyFilter) }}</UButton
        >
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
          :class="{ 'company-directory': !securities }"
          :aria-label="securities ? 'Instrumente in Market Data' : 'Unternehmen in Market Data'"
        >
          <thead>
            <tr v-if="securities">
              <th>Instrument</th>
              <th class="hidden xl:table-cell">Typ</th>
              <th class="hidden lg:table-cell">Unternehmen</th>
              <th class="hidden md:table-cell">Notierung</th>
              <th class="text-right!">Letzter Kurs</th>
              <th class="hidden sm:table-cell" title="Letzter erfolgreicher EODHD-Kursabruf aller Notierungen">
                Letzter Abruf
              </th>
              <th class="text-right!">Aktionen</th>
            </tr>
            <tr v-else>
              <th scope="col">Unternehmen</th>
              <th scope="col">Land</th>
              <th scope="col">Branche</th>
              <th scope="col" class="company-edit text-right!">Aktion</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in visible" :key="tab + row.id">
              <td>
                <button
                  class="block text-left font-semibold hover:text-primary wrap-anywhere"
                  @click="editor = { item: row }"
                >
                  {{ row.name }}
                </button>
                <template v-if="'key' in row">
                  <div class="detail">
                    <span class="xl:hidden">{{ kinds[row.kind] || row.kind }} · </span
                    >{{ row.key.replace(/^crypto:/, '') }}
                    <span v-if="row.wkn"> · WKN {{ row.wkn }}</span>
                  </div>
                  <div v-if="row.organizationId" class="detail lg:hidden">
                    {{ companyNames.get(row.organizationId) }}
                  </div>
                  <div class="detail md:hidden">
                    {{ [row.symbol, row.exchange, row.currency].filter(Boolean).join(' · ') }}
                  </div>
                  <span v-if="!row.currency" class="text-xs text-warning">Währung fehlt</span>
                </template>
                <button
                  v-else-if="row.count"
                  type="button"
                  class="inline-flex items-center gap-1 text-xs text-primary hover:underline"
                  :aria-label="'Instrumente von ' + row.name + ' anzeigen'"
                  @click="showInstruments(row.id)"
                >
                  {{ row.count }} {{ row.count === 1 ? 'Instrument' : 'Instrumente' }}
                  <UIcon name="i-lucide-arrow-right" class="size-3" />
                </button>
              </td>
              <template v-if="'key' in row">
                <td class="hidden xl:table-cell">{{ kinds[row.kind] || row.kind }}</td>
                <td class="hidden lg:table-cell wrap-anywhere">
                  {{ companyNames.get(row.organizationId ?? 0) || '–' }}
                </td>
                <td class="hidden md:table-cell">
                  {{ row.symbol || '–' }}
                  <div class="detail">{{ [row.exchange, row.currency].filter(Boolean).join(' · ') }}</div>
                </td>
                <td class="text-right tabular-nums whitespace-nowrap">
                  <UTooltip v-if="row.latestQuote" :text="quoteDetails(row)">
                    <span class="inline-block" tabindex="0">
                      <strong>{{ quoteText(row.latestQuote) }}</strong>
                      <span class="detail block"
                        >{{ longDate(row.latestQuote.date) }} · {{ row.latestQuote.exchange }}</span
                      >
                    </span>
                  </UTooltip>
                  <span v-else class="text-muted">Kein Kurs</span>
                  <div v-if="row.lastPriceSync" class="detail sm:hidden">
                    Abruf {{ syncTime.format(new Date(row.lastPriceSync)) }}
                  </div>
                </td>
                <td class="hidden sm:table-cell whitespace-nowrap">
                  <time v-if="row.lastPriceSync" :datetime="row.lastPriceSync" class="tabular-nums">{{
                    syncTime.format(new Date(row.lastPriceSync))
                  }}</time>
                  <span v-else class="text-muted">–</span>
                  <div v-if="row.activeFeeds != null" class="detail">
                    {{
                      row.activeFeeds === 0
                        ? 'Kein aktiver Feed'
                        : row.activeFeeds === 1
                          ? '1 aktiver Feed'
                          : row.activeFeeds + ' aktive Feeds'
                    }}
                  </div>
                </td>
              </template>
              <template v-else>
                <td :title="row.countryCode">{{ row.country || '–' }}</td>
                <td>{{ row.industryName?.trim() || '–' }}</td>
              </template>
              <td class="text-right whitespace-nowrap" :class="{ 'company-edit': !securities }">
                <UTooltip
                  v-if="'key' in row"
                  :text="
                    row.activeFeeds === 0 ? 'Zuerst einen EODHD-Feed aktivieren' : 'Kursabruf in Market Data starten'
                  "
                >
                  <span class="inline-flex align-middle">
                    <UButton
                      icon="i-lucide-refresh-cw"
                      variant="ghost"
                      size="sm"
                      :disabled="row.activeFeeds === 0"
                      :aria-label="'Kursabruf für ' + row.name + ' starten'"
                      @click="job = row"
                    />
                  </span>
                </UTooltip>
                <UTooltip text="Bearbeiten">
                  <UButton
                    icon="i-lucide-pencil"
                    variant="ghost"
                    color="neutral"
                    size="sm"
                    :aria-label="row.name + ' bearbeiten'"
                    @click="editor = { item: row }"
                  />
                </UTooltip>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="empty-state" role="status">
        {{
          !securities && loading
            ? 'Unternehmen werden geladen …'
            : companyFilter || search || kind !== 'all'
              ? 'Keine passenden Einträge gefunden.'
              : 'Noch keine Einträge vorhanden.'
        }}
      </p>
      <div
        v-if="filtered.length > pageSize || companyFilter || search || kind !== 'all'"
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
      <MarketDataPriceJob v-if="job" :instrument="job" @close="job = undefined" @started="jobStarted" />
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
  padding: 0.6rem 0.75rem;
}
.directory th {
  padding-inline: 0.75rem;
}
.detail {
  font-size: 0.75rem;
  color: var(--muted);
  overflow-wrap: anywhere;
}
.directory td:first-child {
  width: 26%;
}
.company-directory {
  table-layout: fixed;
}
.company-directory th:first-child {
  width: 36%;
}
.company-directory th:nth-child(2) {
  width: 25%;
}
.company-directory .company-edit {
  width: 5rem;
}
.company-directory td {
  overflow-wrap: anywhere;
}
@media (max-width: 639px) {
  .directory td:first-child {
    width: auto;
  }
  .company-directory :is(th, td) {
    padding-inline: 0.4rem;
    white-space: normal;
  }
  .company-directory .company-edit {
    display: none;
  }
}
</style>
