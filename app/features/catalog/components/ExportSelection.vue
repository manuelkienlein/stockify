<script setup lang="ts">
const { items, loading, error, search, visible, load } = useAdminCatalogList()
const selected = defineModel<string[]>({ required: true })
const page = ref(1)
const pageSize = 25
const displayed = computed(() => visible.value.slice((page.value - 1) * pageSize, page.value * pageSize))
watch(search, () => {
  page.value = 1
})
const selectedIds = computed(() => new Set(selected.value))
const allVisibleSelected = computed(
  () => visible.value.length > 0 && visible.value.every((item) => selectedIds.value.has(item.id)),
)
function toggleVisible() {
  const next = new Set(selected.value)
  for (const item of visible.value) {
    if (allVisibleSelected.value) next.delete(item.id)
    else next.add(item.id)
  }
  selected.value = [...next]
}
</script>
<template>
  <section class="catalog-list" aria-label="Instrumente für den Export auswählen">
    <div class="list-tools">
      <UInput
        v-model="search"
        type="search"
        icon="i-lucide-search"
        aria-label="Katalog durchsuchen"
        placeholder="Name, Symbol, ISIN oder Typ"
      />
      <span v-if="!loading && !error" class="text-muted"
        >{{ visible.length }} Treffer · {{ selected.length }} ausgewählt</span
      >
      <UButton v-if="selected.length" size="sm" color="neutral" variant="ghost" @click="selected = []"
        >Auswahl löschen</UButton
      >
    </div>
    <p v-if="loading" class="empty-state" role="status">Instrumente werden geladen …</p>
    <div v-else-if="error" class="empty-state" role="alert">
      <p>Der Katalog konnte nicht geladen werden. {{ error }}</p>
      <UButton class="mt-2" variant="outline" @click="load">Erneut laden</UButton>
    </div>
    <div v-else-if="visible.length" class="table-scroll">
      <table class="data-table">
        <thead>
          <tr>
            <th scope="col">
              <label
                ><input
                  type="checkbox"
                  :checked="allVisibleSelected"
                  aria-label="Alle Treffer auf allen Seiten auswählen"
                  @change="toggleVisible"
                />
                Alle Treffer</label
              >
            </th>
            <th>Name</th>
            <th>Typ</th>
            <th>Symbol</th>
            <th>ISIN</th>
            <th>Währung</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="item in displayed" :key="item.id">
            <td>
              <input
                :id="'export-' + item.id"
                v-model="selected"
                type="checkbox"
                :value="item.id"
                :aria-label="item.name + ' für Export auswählen'"
              />
            </td>
            <td>
              <label :for="'export-' + item.id">{{ item.name }}</label>
            </td>
            <td>{{ item.category }}</td>
            <td>{{ item.symbol }}</td>
            <td>{{ item.isin || '–' }}</td>
            <td>{{ item.currency }}</td>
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
      class="p-3"
    />
  </section>
</template>

<style scoped>
.catalog-list {
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: 0.7rem;
}
.list-tools {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 1rem;
  padding: 1rem;
  flex-wrap: wrap;
}
.table-scroll {
  overflow-x: auto;
}
tbody label {
  cursor: pointer;
}
tbody tr:hover,
tbody tr:focus-within {
  background: var(--canvas);
}
</style>
