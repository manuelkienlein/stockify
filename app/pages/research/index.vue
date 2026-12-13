<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'

useSeoMeta({ title: 'Wertpapier-Research | Stockify' })

const { catalogAssets: assets, positions, watchlist, toggleWatchlist } = usePortfolio()
const query = ref('')
const category = ref('Alle')
const onlyPortfolio = ref(false)

const categories = computed(() => ['Alle', ...new Set(assets.value.map((asset) => asset.category))])
const positionIds = computed(() => new Set(positions.value.map((position) => position.asset.id)))
const filtered = computed(() => {
  const search = query.value.trim().toLocaleLowerCase('de')
  return assets.value.filter((asset) => {
    const matchesText = `${asset.name} ${asset.symbol} ${asset.isin} ${asset.sector}`
      .toLocaleLowerCase('de')
      .includes(search)
    return (
      matchesText &&
      (category.value === 'Alle' || category.value === asset.category) &&
      (!onlyPortfolio.value || positionIds.value.has(asset.id))
    )
  })
})

function resetFilters() {
  query.value = ''
  category.value = 'Alle'
  onlyPortfolio.value = false
}
</script>

<template>
  <div class="research-page">
    <header class="view-heading">
      <div>
        <h1>Wertpapier-Research</h1>
        <p class="view-subtitle">Aktien und ETFs finden, Kursverläufe ansehen und Kennzahlen prüfen.</p>
      </div>
      <UButton color="neutral" variant="outline" icon="i-lucide-star" :to="pagePaths.watchlist">Watchlist</UButton>
    </header>

    <div class="research-summary">
      <ResearchSummaryCard
        label="Im Katalog"
        :value="`${assets.length} Wertpapiere`"
        tint="violet"
        icon="i-lucide-chart-candlestick"
      />
      <ResearchSummaryCard
        label="Im Portfolio"
        :value="`${positionIds.size} Positionen`"
        tint="blue"
        icon="i-lucide-briefcase-business"
      />
    </div>

    <section class="surface asset-catalog">
      <div class="catalog-header">
        <div>
          <h2>Wertpapierkatalog</h2>
          <p>Instrumentenkatalog und verfügbare Depotbewertungen</p>
        </div>
        <span class="catalog-count" aria-live="polite"
          >{{ filtered.length }} {{ filtered.length === 1 ? 'Ergebnis' : 'Ergebnisse' }}</span
        >
      </div>
      <div class="catalog-controls">
        <UInput
          v-model="query"
          type="search"
          icon="i-lucide-search"
          placeholder="Name, Ticker oder ISIN"
          aria-label="Wertpapiere suchen"
          class="catalog-query"
        />
        <USelect v-model="category" :items="categories" aria-label="Anlageklasse" class="catalog-category" />
        <UCheckbox v-model="onlyPortfolio" label="Im Portfolio" />
      </div>
      <ResearchAssetTable v-if="filtered.length" :items="filtered" :saved="watchlist" @toggle="toggleWatchlist" />
      <div v-else-if="!assets.length" class="empty-state research-empty">
        <UIcon name="i-lucide-upload" />
        <h3>Wertpapierkatalog ist leer</h3>
        <p>Hier erscheinen die von der Administration gepflegten Instrumente.</p>
        <UButton color="neutral" variant="outline" :to="pagePaths.importTransactions">CSV importieren</UButton>
      </div>
      <div v-else class="empty-state research-empty">
        <UIcon name="i-lucide-search-x" />
        <h3>Keine passenden Wertpapiere</h3>
        <p>Ändere den Suchbegriff oder setze die Filter zurück.</p>
        <UButton color="neutral" variant="outline" @click="resetFilters">Filter zurücksetzen</UButton>
      </div>
    </section>
  </div>
</template>

<style scoped>
.research-page {
  min-width: 0;
}
.research-summary {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  margin-bottom: 20px;
}
.asset-catalog {
  overflow: hidden;
  min-width: 0;
}
.catalog-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 15px;
  padding: 18px 20px 14px;
}
.catalog-header h2 {
  font-size: 1.1rem;
  letter-spacing: -0.022em;
  font-weight: 720;
}
.catalog-header p {
  color: var(--muted);
  font-size: 0.85rem;
  margin-top: 4px;
}
.catalog-count {
  background: #f0edff;
  color: #5841c9;
  font-size: 0.77rem;
  font-weight: 650;
  border-radius: 6px;
  padding: 3px 7px;
  white-space: nowrap;
  flex-shrink: 0;
}
.catalog-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 13px;
  padding: 0 20px 17px;
}
.catalog-query {
  width: min(100%, 300px);
}
.catalog-category {
  min-width: 126px;
}
.research-empty {
  padding-block: 36px;
  border-top: 1px solid var(--line);
}
@media (max-width: 730px) {
  .research-summary {
    gap: 10px;
  }
}
@media (max-width: 400px) {
  .catalog-header,
  .catalog-controls {
    padding-inline: 12px;
  }
  .catalog-count {
    display: none;
  }
}
</style>
