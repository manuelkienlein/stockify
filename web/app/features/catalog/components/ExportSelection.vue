<script setup lang="ts">
import { toggleMatches } from '~/features/catalog/utils/exchange'

const { items, loading, error, search, visible, load } = useAdminCatalogList()
const selected = defineModel<string[]>({ required: true })
const { backendRevision } = usePortfolio()
watch(backendRevision, load)
const page = ref(1)
const pageSize = 25
const table = useTemplateRef<HTMLElement>('table')
const displayed = computed(() => visible.value.slice((page.value - 1) * pageSize, page.value * pageSize))
const selectedIds = computed(() => new Set(selected.value))
const matchIds = computed(() => visible.value.map((item) => item.id))
const matchCount = computed(() => matchIds.value.filter((id) => selectedIds.value.has(id)).length)
const allMatches = computed(() => matchIds.value.length > 0 && matchCount.value === matchIds.value.length)

watch(search, () => {
  page.value = 1
})
watch([search, page], () => table.value?.scrollTo({ top: 0 }))
</script>

<template>
  <section class="catalog-list" aria-label="Instrumente für den Export auswählen">
    <div class="grid gap-3 p-3">
      <UInput
        v-model="search"
        type="search"
        icon="i-lucide-search"
        aria-label="Katalog durchsuchen"
        placeholder="Name, Symbol, ISIN, Typ"
        class="w-full"
        @keydown.enter.prevent
      />
      <div v-if="!loading && !error" class="flex flex-wrap items-center justify-between gap-2 text-sm">
        <label v-if="visible.length" class="flex cursor-pointer items-center gap-2 font-medium">
          <input
            type="checkbox"
            :checked="allMatches"
            :indeterminate="matchCount > 0 && !allMatches"
            @change="selected = toggleMatches(selected, matchIds)"
          />
          {{ visible.length === 1 ? '1 Treffer' : 'Alle ' + visible.length.toLocaleString('de-DE') + ' Treffer' }}
          <span v-if="visible.length > pageSize" class="text-xs font-normal text-muted">auf allen Seiten</span>
        </label>
        <div class="flex flex-wrap items-center gap-2">
          <span role="status" class="text-xs text-muted">
            {{ selected.length.toLocaleString('de-DE') }} ausgewählt
            <template v-if="selected.length > matchCount">
              · {{ (selected.length - matchCount).toLocaleString('de-DE') }} außerhalb der Suche
            </template>
          </span>
          <UButton
            v-if="selected.length"
            type="button"
            size="xs"
            color="neutral"
            variant="ghost"
            @click="selected = []"
          >
            Alle Instrumente abwählen
          </UButton>
        </div>
      </div>
    </div>
    <p v-if="loading" class="empty-state" role="status">Instrumente werden geladen …</p>
    <div v-else-if="error" class="empty-state" role="alert">
      <p>Der Katalog konnte nicht geladen werden. {{ error }}</p>
      <UButton type="button" class="mt-2" variant="outline" @click="load">Erneut laden</UButton>
    </div>
    <div v-else-if="visible.length" ref="table" class="table-scroll">
      <table class="data-table">
        <thead>
          <tr>
            <th scope="col">Instrument</th>
            <th scope="col" class="max-sm:hidden">Typ</th>
            <th scope="col" class="max-sm:hidden">Währung</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="item in displayed" :key="item.id" :class="{ selected: selectedIds.has(item.id) }">
            <td>
              <label class="flex cursor-pointer items-center gap-3">
                <input
                  v-model="selected"
                  type="checkbox"
                  :value="item.id"
                  :aria-label="item.name + ' für Export auswählen'"
                />
                <span class="grid min-w-0 gap-0.5 wrap-anywhere">
                  <strong class="font-medium">{{ item.name }}</strong>
                  <small class="text-muted"
                    >{{ item.symbol }}<template v-if="item.isin"> · {{ item.isin }}</template></small
                  >
                  <small class="text-muted sm:hidden">{{ item.category }} · {{ item.currency }}</small>
                </span>
              </label>
            </td>
            <td class="max-sm:hidden">{{ item.category }}</td>
            <td class="max-sm:hidden">{{ item.currency }}</td>
          </tr>
        </tbody>
      </table>
    </div>
    <p v-else class="empty-state">
      {{ items.length ? 'Keine passenden Instrumente gefunden.' : 'Der Katalog enthält noch keine Instrumente.' }}
    </p>
    <UPagination
      v-if="visible.length > pageSize"
      v-model:page="page"
      :items-per-page="pageSize"
      :total="visible.length"
      :sibling-count="0"
      size="sm"
      class="overflow-x-auto p-3"
    />
  </section>
</template>

<style scoped>
.catalog-list {
  min-width: 0;
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: 0.7rem;
}
input[type='checkbox'] {
  width: 1rem;
  height: 1rem;
  flex: none;
  cursor: pointer;
  accent-color: var(--primary);
}
.table-scroll {
  max-height: min(45vh, 26rem);
  overflow: auto;
  border-block: 1px solid var(--line);
}
th {
  position: sticky;
  top: 0;
}
tbody tr.selected {
  background: #f7f6ff;
}
tbody tr:hover,
tbody tr:focus-within {
  background: var(--canvas);
}
</style>
