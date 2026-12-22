<script setup lang="ts">
import type { CatalogSelection, MarketDataSelection, MarketDataset, PullStatus } from '~/shared/api/generated/stockify'
import {
  type catalogRows,
  selection,
  suitable,
  datasets,
  groups,
  eligibleGroup,
  type Group,
  type RemoteRow,
} from '~/features/catalog/utils/market-selection'
import { pagePaths } from '~/shared/utils/page-paths'

const props = defineProps<{
  busy: boolean
  revision: number
  remote: PullStatus
  data?: CatalogSelection
  rows: ReturnType<typeof catalogRows>
  active: Set<string>
}>()
const emit = defineEmits<{
  pull: [scope: MarketDataSelection, full: boolean]
  change: [rows: RemoteRow[] | 'all', enabled: boolean]
  reload: []
}>()
const route = useRoute()
const search = ref('')
const category = ref<Group>('instruments')
const dataset = ref<MarketDataset>('ALL')
const filter = ref('all')
const full = ref(false)
const selected = ref(new Set<string>())
const manage = ref(false)
const statusOpen = ref(false)
const options = Object.entries(datasets).map(([value, label]) => ({ value, label }))
const page = ref(1)
const pageSize = 40
const allRows = computed(() => Object.values(props.rows).flat())
const chosen = computed(() => allRows.value.filter((r) => !r.disabled && selected.value.has(r.key)))
const manual = computed(() => chosen.value.filter((r) => suitable(r, dataset.value)))
// A manual rate can share its currency pair with an ECB rate. Only the ECB row can be synced.
function isActive(row: RemoteRow) {
  return props.active.has(row.key) && !(row.category === 'pairs' && row.disabled)
}
const displayed = computed(() => {
  const term = search.value.toLowerCase().trim()
  return props.rows[category.value].filter((r) => {
    if (
      (filter.value === 'automatic' && !isActive(r)) ||
      (filter.value === 'pending' && !r.pending) ||
      (filter.value === 'portfolio' && !r.portfolio) ||
      (filter.value === 'local' && !r.local)
    )
      return false
    if (filter.value === 'selected' && !selected.value.has(r.key)) return false
    return [r.key, r.name, r.detail].some((v) => v.toLowerCase().includes(term))
  })
})
const visible = computed(() => displayed.value.slice((page.value - 1) * pageSize, page.value * pageSize))
const filtered = computed(() => displayed.value.filter((r) => !r.disabled))
const selectedInFilter = computed(() => filtered.value.filter((r) => selected.value.has(r.key)).length)
const hidden = computed(() => chosen.value.length - selectedInFilter.value)
const pending = computed(() => props.rows.instruments.filter((r) => r.pending && !r.disabled))
const unmatched = computed(() => Math.max(0, (props.data?.pending.length ?? 0) - pending.value.length))
const allLabel = computed(() =>
  dataset.value === 'ALL' ? 'Alle abrufen' : 'Alle ' + datasets[dataset.value].replace(/^Nur /, '') + ' abrufen',
)
const filters = computed(() => [
  { label: 'Alle Einträge', value: 'all' },
  { label: 'Automatisch', value: 'automatic' },
  { label: 'Ausgewählt', value: 'selected' },
  ...(category.value === 'instruments'
    ? [
        { label: 'Offene Zuordnungen', value: 'pending' },
        { label: 'Aktives Depot', value: 'portfolio' },
        { label: 'Lokal vorhanden', value: 'local' },
      ]
    : []),
])
watch([search, filter, category, dataset], () => {
  page.value = 1
})
watch(displayed, (items) => {
  page.value = Math.max(1, Math.min(page.value, Math.ceil(items.length / pageSize)))
})
function group(key: Group) {
  if (!eligibleGroup(key, dataset.value)) dataset.value = 'ALL'
  category.value = key
  search.value = ''
  filter.value = 'all'
}
watch(dataset, (value) => {
  if (!eligibleGroup(category.value, value)) group(value === 'FX' ? 'pairs' : 'instruments')
})
function toggle(items: RemoteRow[], checked: boolean) {
  for (const row of items)
    if (!row.disabled) {
      if (checked) selected.value.add(row.key)
      else selected.value.delete(row.key)
    }
}
function preset(mode: 'pending' | 'portfolio') {
  if (dataset.value === 'FX') dataset.value = 'ALL'
  group('instruments')
  filter.value = mode
  selected.value = new Set(props.rows.instruments.filter((row) => row[mode] && !row.disabled).map((r) => r.key))
}
watch(
  () => props.data,
  (current, previous) => {
    if (current && !previous && route.query.pending === '1') preset('pending')
  },
  { immediate: true },
)

const additions = computed(() => chosen.value.filter((row) => !props.active.has(row.key)))
function addChosen() {
  if (
    hidden.value &&
    !window.confirm('Auswahl hinzufügen? ' + hidden.value + ' ausgewählte Einträge liegen außerhalb des Filters.')
  )
    return
  emit('change', additions.value, true)
}

function pull(scope: 'all' | 'selected' | RemoteRow) {
  if (props.busy) return
  const all = scope === 'all'
  const list = typeof scope === 'object' ? [scope] : manual.value
  if (!all && !list.length) return
  if (
    all &&
    !window.confirm(
      datasets[dataset.value] + ' für den gesamten Dienst abrufen? Suchfilter und Häkchen werden ignoriert.',
    )
  )
    return
  const shown = new Set(displayed.value.map((row) => row.key))
  const hiddenManual = list.filter((row) => !shown.has(row.key)).length
  if (
    scope === 'selected' &&
    hiddenManual > 0 &&
    !window.confirm(
      'Alle ' +
        list.length +
        ' ausgewählten Einträge abrufen? ' +
        hiddenManual +
        ' davon liegen außerhalb des Filters.',
    )
  )
    return
  emit('pull', selection(dataset.value, list, all), full.value)
}
</script>
<template>
  <div v-if="data" class="grid min-w-0 gap-3">
    <div class="flex flex-wrap gap-2 items-center justify-between">
      <UButton
        v-if="manage && data.management"
        size="sm"
        icon="i-lucide-arrow-left"
        color="neutral"
        variant="ghost"
        @click="manage = false"
        >Zurück zur Übernahme</UButton
      >
      <template v-else>
        <p class="text-sm text-muted flex items-center gap-2">
          <UIcon name="i-lucide-cloud-download" class="size-5 shrink-0" />
          {{
            remote.nextScheduledAt
              ? 'Per Klick lokal hinzufügen und regelmäßig synchronisieren.'
              : 'Per Klick lokal hinzufügen und für den Zeitplan vormerken.'
          }}
        </p>
        <div class="flex flex-wrap items-center gap-2">
          <UButton
            v-if="active.size || data.subscription.all"
            color="neutral"
            size="sm"
            variant="ghost"
            :disabled="busy"
            @click="emit('change', 'all', false)"
            >Alle stoppen</UButton
          >
          <UButton
            v-if="data.management"
            size="sm"
            variant="outline"
            color="neutral"
            icon="i-lucide-server-cog"
            @click="manage = true"
            >Dienst verwalten</UButton
          >
        </div>
      </template>
    </div>
    <MarketDataManagement
      v-if="manage && data.management"
      :instruments="data.catalog.instruments"
      :revision="revision"
      :currencies="data.catalog.currencies"
      @changed="emit('reload')"
    />
    <template v-else>
      <slot />
      <section class="surface overflow-hidden">
        <div class="px-4 py-3 grid gap-3">
          <div class="flex flex-wrap gap-3 items-center justify-between">
            <div class="choice-bar" role="group" aria-label="Katalogbereich">
              <button v-for="(label, key) in groups" :key="key" :aria-pressed="category === key" @click="group(key)">
                {{ label }} {{ rows[key].length }}
              </button>
            </div>
            <div class="flex flex-wrap items-center gap-2">
              <UInput
                v-model="search"
                type="search"
                icon="i-lucide-search"
                placeholder="Name, ISIN oder Kürzel"
                aria-label="Market Data durchsuchen"
              />
              <USelect v-model="filter" :items="filters" aria-label="Einträge filtern" />
            </div>
          </div>
          <div class="flex flex-wrap gap-x-3 gap-y-2 items-center">
            <UButton
              v-if="data.pending.length"
              size="sm"
              variant="soft"
              icon="i-lucide-list-checks"
              :disabled="!pending.length"
              @click="preset('pending')"
              >Offene Zuordnungen auswählen ({{ pending.length }})</UButton
            >
            <UButton
              v-if="rows.instruments.some((row) => row.portfolio && !row.disabled)"
              size="sm"
              variant="ghost"
              color="neutral"
              icon="i-lucide-wallet"
              @click="preset('portfolio')"
              >Aktives Depot auswählen</UButton
            >
            <UButton v-if="selected.size" size="sm" variant="ghost" color="neutral" @click="selected.clear()"
              >Auswahl leeren</UButton
            >
            <span v-if="hidden" class="text-xs text-muted">{{ hidden }} ausgewählt außerhalb des Filters</span>
            <UButton
              class="ml-auto"
              size="sm"
              variant="link"
              :to="pagePaths.instrumentMappings"
              trailing-icon="i-lucide-arrow-right"
              >Zuordnungen prüfen</UButton
            >
          </div>
          <p v-if="unmatched && filter === 'pending'" class="text-sm text-muted">
            {{ unmatched }} {{ unmatched === 1 ? 'offene Kennung ist' : 'offene Kennungen sind' }} bei diesem Dienst
            nicht abrufbar.
          </p>
          <div class="flex flex-wrap items-center justify-between gap-2 border-t border-default pt-3">
            <div class="flex flex-wrap items-center gap-2">
              <UButton
                v-if="!chosen.length"
                icon="i-lucide-cloud-sync"
                size="sm"
                :disabled="busy || (data.subscription.all && data.subscription.dataset === 'ALL')"
                @click="emit('change', 'all', true)"
                >Alle hinzufügen</UButton
              >
              <UButton
                v-else
                icon="i-lucide-cloud-sync"
                size="sm"
                :disabled="busy || !additions.length"
                @click="addChosen"
                >{{
                  additions.length ? 'Auswahl hinzufügen (' + additions.length + ')' : 'Bereits hinzugefügt'
                }}</UButton
              >
            </div>
            <div class="flex flex-wrap items-center gap-2">
              <span class="text-xs text-muted">Einmaliger Abruf</span>
              <USelect v-model="dataset" size="sm" :items="options" aria-label="Datenart für einmaligen Abruf" />
              <label
                v-if="dataset === 'ALL' && remote.watermark && !chosen.length"
                class="text-xs text-muted inline-flex items-center gap-1"
              >
                <input v-model="full" type="checkbox" /> Gesamte Historie
              </label>
              <UButton
                v-if="!chosen.length"
                size="sm"
                variant="outline"
                color="neutral"
                icon="i-lucide-download"
                :disabled="busy"
                @click="pull('all')"
                >{{ allLabel }}</UButton
              >
              <UButton
                v-else
                size="sm"
                variant="outline"
                color="neutral"
                icon="i-lucide-download"
                :disabled="busy || !manual.length"
                @click="pull('selected')"
                >Auswahl abrufen ({{ manual.length }})</UButton
              >
            </div>
          </div>
        </div>
        <div v-if="displayed.length" class="overflow-x-auto">
          <table class="data-table">
            <thead>
              <tr>
                <th class="w-10">
                  <input
                    type="checkbox"
                    aria-label="Alle abrufbaren Einträge im Filter auswählen"
                    :disabled="!filtered.length"
                    :checked="!!filtered.length && filtered.length === selectedInFilter"
                    :indeterminate="selectedInFilter > 0 && selectedInFilter < filtered.length"
                    @change="toggle(filtered, ($event.target as HTMLInputElement).checked)"
                  />
                </th>
                <th class="w-12" aria-label="Automatische Synchronisierung">Sync</th>
                <th>{{ groups[category] }}</th>
                <th>{{ category === 'instruments' ? 'ISIN / Kürzel' : 'Kennung' }}</th>
                <th>Status</th>
                <th class="text-right!">Aktion</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="row in visible"
                :key="row.key + row.detail"
                :class="{ 'bg-primary/5': selected.has(row.key) && !row.disabled }"
              >
                <td>
                  <input
                    type="checkbox"
                    :aria-label="row.name + ' auswählen'"
                    :disabled="!!row.disabled"
                    :checked="selected.has(row.key) && !row.disabled"
                    @change="toggle([row], ($event.target as HTMLInputElement).checked)"
                  />
                </td>
                <td>
                  <MarketDataSyncButton
                    :name="row.name"
                    :active="isActive(row)"
                    :local="row.local"
                    :paused="!remote.nextScheduledAt"
                    :unavailable="isActive(row) ? undefined : row.disabled"
                    :disabled="busy"
                    @toggle="emit('change', [row], !isActive(row))"
                  />
                </td>
                <td>
                  <div class="font-semibold">{{ row.name }}</div>
                  <div class="text-xs text-muted">{{ row.detail }}</div>
                </td>
                <td class="font-mono text-xs">{{ row.key.replace(/^crypto:/, '') }}</td>
                <td>
                  <span v-if="row.disabled" class="text-xs text-muted">{{ row.disabled }}</span>
                  <div v-else class="flex gap-1 flex-wrap">
                    <UBadge v-if="row.pending" color="warning" variant="subtle">Vorgemerkt</UBadge>
                    <UBadge v-else-if="row.local" color="neutral" variant="subtle">{{
                      row.portfolio ? 'Im Depot' : 'Lokal'
                    }}</UBadge>
                    <UBadge v-else-if="row.category === 'instruments'" color="info" variant="subtle">Neu</UBadge>
                    <UBadge v-if="active.has(row.key)" color="success" variant="subtle">{{
                      remote.nextScheduledAt ? 'Automatisch' : 'Zeitplan aus'
                    }}</UBadge>
                    <span v-else-if="row.category !== 'instruments'" class="text-xs text-muted">Verfügbar</span>
                  </div>
                </td>
                <td class="text-right">
                  <UButton
                    size="sm"
                    variant="soft"
                    :disabled="busy || !suitable(row, dataset)"
                    :aria-label="row.name + ' abrufen'"
                    @click="pull(row)"
                    >Abrufen</UButton
                  >
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="empty-state">Keine passenden Einträge gefunden.</p>
        <div
          v-if="displayed.length > pageSize"
          class="flex flex-wrap items-center justify-between p-3 border-t border-default gap-2"
        >
          <span class="text-sm text-muted">{{ displayed.length }} Einträge</span>
          <UPagination
            v-model:page="page"
            :items-per-page="pageSize"
            :total="displayed.length"
            :sibling-count="1"
            size="sm"
          />
        </div>
      </section>
      <UButton
        size="sm"
        color="neutral"
        variant="ghost"
        class="justify-self-start"
        icon="i-lucide-activity"
        :aria-expanded="statusOpen"
        :trailing-icon="statusOpen ? 'i-lucide-chevron-up' : 'i-lucide-chevron-down'"
        @click="statusOpen = !statusOpen"
        >Anbieterstatus und Kontingent</UButton
      >
      <MarketDataStatusPanel v-if="statusOpen" :revision="revision" />
    </template>
  </div>
</template>
<style scoped>
input[type='checkbox'] {
  width: 1rem;
  height: 1rem;
  accent-color: var(--primary);
  vertical-align: middle;
}
.data-table :is(th, td):nth-child(2) {
  width: 2.5rem;
  padding-inline: 0.25rem;
  text-align: center;
}
.data-table td:nth-child(3) {
  min-width: 12rem;
  overflow-wrap: anywhere;
}
</style>
