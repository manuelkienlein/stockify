<script setup lang="ts">
useSeoMeta({ title: 'Import & Export | Stockify' })
const sections = [
  { id: 'export', label: 'Exportieren', icon: 'i-lucide-download' },
  { id: 'import', label: 'Marktdaten importieren', icon: 'i-lucide-upload' },
] as const
const section = ref<(typeof sections)[number]['id']>('export')
const busy = ref(false)
</script>

<template>
  <div>
    <header class="view-heading">
      <div>
        <h1>Import &amp; Export</h1>
        <p class="view-subtitle">Marktdaten und Stammdaten als CSV oder ZIP austauschen.</p>
      </div>
    </header>
    <nav class="exchange-nav" aria-label="Datenübertragung">
      <button
        v-for="item in sections"
        :key="item.id"
        type="button"
        :disabled="busy"
        :aria-pressed="section === item.id"
        @click="section = item.id"
      >
        <UIcon :name="item.icon" class="size-4" />{{ item.label }}
      </button>
    </nav>
    <CatalogExchange v-show="section === 'export'" v-model:busy="busy" />
    <MarketImport v-show="section === 'import'" v-model:busy="busy" />
  </div>
</template>

<style scoped>
.exchange-nav {
  display: flex;
  flex-wrap: wrap;
  gap: 1.25rem;
  margin-bottom: 1.25rem;
  border-bottom: 1px solid var(--line);
  overflow-x: auto;
  scrollbar-width: none;
}
.exchange-nav button {
  display: inline-flex;
  align-items: center;
  gap: 0.45rem;
  padding: 0.7rem 0.4rem;
  border-bottom: 2px solid transparent;
  white-space: nowrap;
  font-size: 0.875rem;
  font-weight: 600;
  color: var(--muted);
}
.exchange-nav button:focus-visible {
  outline-offset: -2px;
}
.exchange-nav button[aria-pressed='true'] {
  border-color: var(--primary);
  color: var(--primary);
}
.exchange-layout {
  display: grid;
  align-items: start;
  gap: 1.15rem;
  min-width: 0;
  grid-template-columns: minmax(0, 1fr);
}
@media (min-width: 1080px) {
  .exchange-layout {
    grid-template-columns: minmax(0, 1fr) clamp(18rem, 24vw, 22rem);
  }
}
</style>
