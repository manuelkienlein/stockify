<script setup lang="ts">
import { stockifyApi } from '~/utils/stockify-api'
import { catalogError } from '~/utils/catalog'
import type { Asset } from '~/utils/portfolio-data'

useSeoMeta({ title: 'Instrumentenkatalog verwalten | Stockify' })
const { apiBase } = usePortfolio()
const api = stockifyApi(apiBase)
const items = shallowRef<Asset[]>([])
const loading = ref(true)
const error = ref('')
const search = ref('')
const visible = computed(() => {
  const term = search.value.trim().toLocaleLowerCase('de')
  return items.value.filter(item => [item.name, item.symbol, item.isin, item.category].some(value => value.toLocaleLowerCase('de').includes(term)))
})
const editPath = (id: string) => '/admin/katalog/' + encodeURIComponent(id) + '/bearbeiten'
function openInstrument(id: string) {
  return navigateTo(editPath(id))
}
async function load() {
  error.value = ''
  loading.value = true
  try { items.value = await api.catalog() }
  catch (e) { error.value = catalogError(e) }
  finally { loading.value = false }
}
onMounted(load)
</script>

<template>
  <div class="grid gap-5">
    <header class="view-heading">
      <h1>Instrumentenkatalog</h1>
      <UButton to="/admin/katalog/neu" icon="i-lucide-plus">Instrument anlegen</UButton>
    </header>
    <section class="surface catalog-list" aria-label="Alle Instrumente">
      <div class="list-tools">
        <UInput v-model="search" type="search" icon="i-lucide-search" aria-label="Katalog durchsuchen" placeholder="Name, Symbol, ISIN oder Typ" />
        <span v-if="!loading && !error" class="text-muted">{{ visible.length }} Instrumente</span>
      </div>
      <p v-if="loading" class="empty-state" role="status">Instrumente werden geladen …</p>
      <div v-else-if="error" class="empty-state" role="alert">
        <p>Der Katalog konnte nicht geladen werden. {{ error }}</p>
        <UButton class="mt-2" variant="outline" @click="load">Erneut laden</UButton>
      </div>
      <div v-else-if="visible.length" class="table-scroll">
        <table class="data-table">
          <thead><tr><th>Name</th><th>Typ</th><th>Symbol</th><th>ISIN</th><th>Währung</th></tr></thead>
          <tbody><tr v-for="item in visible" :key="item.id" @click="openInstrument(item.id)">
            <td><NuxtLink :to="editPath(item.id)" class="instrument-link" @click.stop>{{ item.name }}</NuxtLink></td>
            <td>{{ item.category }}</td><td>{{ item.symbol }}</td><td>{{ item.isin || '–' }}</td><td>{{ item.currency }}</td>
          </tr></tbody>
        </table>
      </div>
      <p v-else class="empty-state">{{ items.length ? 'Keine passenden Instrumente gefunden.' : 'Der Katalog enthält noch keine Instrumente.' }}</p>
    </section>
  </div>
</template>

<style scoped>
.catalog-list{overflow:hidden}.list-tools{display:flex;align-items:center;justify-content:space-between;gap:1rem;padding:1rem;flex-wrap:wrap}
.table-scroll{overflow-x:auto}tbody tr{cursor:pointer}tbody tr:hover,tbody tr:focus-within{background:var(--canvas)}
.instrument-link{display:block;font-weight:600}.instrument-link:focus-visible{outline:2px solid var(--primary)}
</style>
