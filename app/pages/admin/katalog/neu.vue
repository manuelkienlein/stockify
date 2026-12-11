<script setup lang="ts">
useSeoMeta({ title: 'Instrument anlegen | Stockify' })
</script>
<template>
  <div class="grid gap-4">
    <NuxtLink class="text-muted" to="/admin/katalog">← Instrumentenkatalog</NuxtLink>
    <header class="view-heading"><h1>Instrument anlegen</h1></header>
    <CatalogEditor />
  </div>
</template>
