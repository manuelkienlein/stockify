<script setup lang="ts">
defineProps<{ label: string; sortable?: boolean }>()
const compare = ref(false)
</script>
<template>
  <div class="responsive-table" :class="{ 'show-comparison': compare }" tabindex="0" role="region" :aria-label="label">
    <div class="table-switch">
      <UButton
        size="sm"
        variant="outline"
        color="neutral"
        :icon="compare ? 'i-lucide-list' : 'i-lucide-table'"
        @click="compare = !compare"
      >
        {{ compare ? 'Karten anzeigen' : sortable ? 'Tabelle und Sortierung' : 'Tabelle anzeigen' }}
      </UButton>
      <span v-if="compare" class="text-sm text-muted">Seitlich scrollen, um alle Werte zu sehen</span>
    </div>
    <slot />
  </div>
</template>
<style>
/* The available width also reflects the sidebar. Slotted tables share these selectors. */

.responsive-table {
  container-type: inline-size;
  overflow: auto;
}
.table-switch {
  display: none;
}
@container (max-width: 52rem) {
  .responsive-table .table-switch {
    display: flex;
    align-items: center;
    gap: 0.5rem;
    flex-wrap: wrap;
    padding: 0.5rem 1rem 1rem;
    position: sticky;
    left: 0;
  }
  .responsive-table.show-comparison .data-table tr > :first-child {
    position: sticky;
    left: 0;
    background: var(--canvas);
    max-width: 48cqw;
    overflow-wrap: anywhere;
    white-space: normal;
  }
  .responsive-table:not(.show-comparison) .row-cards {
    display: block;
    min-width: 0;
    width: 100%;
  }
  .responsive-table:not(.show-comparison) .row-cards thead {
    display: none;
  }
  .responsive-table:not(.show-comparison) .row-cards tbody {
    display: block;
  }
  .responsive-table:not(.show-comparison) .row-cards tr {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    padding: 1rem;
    gap: 0.4rem;
    border-top: 1px solid var(--line);
  }
  .responsive-table:not(.show-comparison) .row-cards tr :is(td, th) {
    display: block;
    padding: 0;
    border: 0;
    white-space: normal;
    overflow-wrap: anywhere;
  }
  .responsive-table:not(.show-comparison) .row-cards td[data-label] {
    display: flow-root;
    min-height: 1.6em;
    text-align: right;
  }
  .responsive-table:not(.show-comparison) .row-cards td[data-label]::before {
    content: attr(data-label);
    float: left;
    margin-right: 0.6rem;
    max-width: 48%;
    color: var(--muted);
    font-size: 0.8125rem;
    text-align: left;
  }
  .responsive-table .row-cards :is(td, th) a {
    max-width: 100%;
    overflow-wrap: anywhere;
  }
}
</style>
