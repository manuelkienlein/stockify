<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'

useSeoMeta({ title: 'Watchlist | Stockify' })

const { catalogAssets: assets, watchlist, toggleWatchlist } = usePortfolio()
const toast = useToast()
const assetToAdd = ref<string>()
const adding = ref(false)
const watchedAssets = computed(() => assets.value.filter((asset) => watchlist.value.includes(asset.id)))
const selectable = computed(() =>
  assets.value
    .filter((asset) => !watchlist.value.includes(asset.id))
    .map((asset) => ({ label: `${asset.name} · ${asset.symbol}`, value: asset.id })),
)

async function addSelected() {
  const asset = assets.value.find((item) => item.id === assetToAdd.value)
  if (!asset || watchlist.value.includes(asset.id) || adding.value) return

  adding.value = true
  try {
    if (await toggleWatchlist(asset.id)) {
      assetToAdd.value = undefined
      toast.add({ title: `${asset.name} hinzugefügt`, icon: 'i-lucide-check', color: 'success' })
    }
  } finally {
    adding.value = false
  }
}
</script>

<template>
  <div class="watchlist-page">
    <header class="view-heading">
      <div>
        <h1>Watchlist</h1>
        <p class="view-subtitle">Behalte Wertpapiere im Blick, die für dein Portfolio interessant sind.</p>
      </div>
      <UButton color="neutral" variant="outline" icon="i-lucide-search" :to="pagePaths.research"
        >Research öffnen</UButton
      >
    </header>

    <div class="watch-summary">
      <ResearchSummaryCard
        label="Beobachtet"
        :value="`${watchedAssets.length} Wertpapiere`"
        tint="violet"
        icon="i-lucide-star"
      />
    </div>

    <section class="surface watch-table">
      <div class="watch-table-header">
        <div>
          <h2>Beobachtete Wertpapiere</h2>
          <p>Letzte Kurse in Handelswährung</p>
        </div>
        <form v-if="selectable.length" class="watch-add" @submit.prevent="addSelected">
          <USelectMenu
            v-model="assetToAdd"
            value-key="value"
            :items="selectable"
            placeholder="Wertpapier wählen"
            aria-label="Wertpapier zur Watchlist hinzufügen"
          />
          <UButton type="submit" icon="i-lucide-plus" :disabled="!assetToAdd" :loading="adding">Hinzufügen</UButton>
        </form>
      </div>
      <ResearchAssetTable
        v-if="watchedAssets.length"
        :items="watchedAssets"
        :saved="watchlist"
        @toggle="toggleWatchlist"
      />
      <div v-else class="empty-state watch-empty">
        <UIcon name="i-lucide-star" />
        <h3>Deine Watchlist ist leer</h3>
        <p v-if="assets.length">Wähle oben ein Wertpapier oder markiere es direkt im Research.</p>
        <p v-else>Importiere einen Trade-Republic-Export, um Wertpapiere zu deiner Watchlist hinzuzufügen.</p>
        <UButton v-if="!assets.length" color="neutral" variant="outline" :to="pagePaths.importTransactions"
          >CSV importieren</UButton
        >
      </div>
    </section>
  </div>
</template>

<style scoped>
.watchlist-page {
  min-width: 0;
}
.watch-summary {
  width: min(100%, 360px);
  margin-bottom: 20px;
}
.watch-table {
  overflow: hidden;
  min-width: 0;
}
.watch-table-header {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 18px 20px;
}
.watch-table-header h2 {
  font-size: 1.1rem;
  font-weight: 720;
  letter-spacing: -0.023em;
}
.watch-table-header p {
  color: var(--muted);
  font-size: 0.85rem;
  margin-top: 4px;
}
.watch-add {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.watch-add > :first-child {
  width: min(245px, 100%);
}
.watch-empty {
  border-top: 1px solid var(--line);
  padding-block: 40px;
}
@media (max-width: 520px) {
  .watch-table-header {
    padding-inline: 13px;
  }
  .watch-add {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    width: 100%;
  }
  .watch-add > :first-child {
    width: 100%;
  }
}
</style>
