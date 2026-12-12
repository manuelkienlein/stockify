<script setup lang="ts">
useSeoMeta({ title: 'Import & Export | Stockify' })
const sections = [
  { id: 'export', label: 'Exportieren', icon: 'i-lucide-download' },
  { id: 'import', label: 'Importieren', icon: 'i-lucide-upload' },
] as const
const section = ref<(typeof sections)[number]['id']>('export')
const busy = ref(false)
</script>

<template>
  <div>
    <header class="view-heading">
      <div>
        <h1>Import &amp; Export</h1>
        <p class="view-subtitle">Marktdaten als CSV oder ZIP austauschen.</p>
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
    <CatalogExchange v-if="section === 'export'" v-model:busy="busy" />
    <MarketImport v-else v-model:busy="busy" />
  </div>
</template>

<style scoped>
.exchange-nav {
  display: flex;
  gap: 1.25rem;
  margin-bottom: 1.25rem;
  border-bottom: 1px solid var(--line);
  overflow-x: auto;
}
.exchange-nav button {
  display: inline-flex;
  align-items: center;
  gap: 0.45rem;
  padding: 0.65rem 0.15rem;
  border-bottom: 2px solid transparent;
  white-space: nowrap;
  font-size: 0.875rem;
  font-weight: 600;
  color: var(--muted);
}
.exchange-nav button[aria-pressed='true'] {
  border-color: var(--primary);
  color: var(--primary);
}
</style>
