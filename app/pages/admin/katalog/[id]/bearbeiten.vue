<script setup lang="ts">
const route = useRoute()
const id = computed(() => String(route.params.id))
useSeoMeta({ title: 'Instrument bearbeiten | Stockify' })
</script>
<template>
  <div class="grid gap-4">
    <NuxtLink class="text-muted" to="/admin/katalog">← Instrumentenkatalog</NuxtLink>
    <header class="view-heading"><h1>Instrument bearbeiten</h1></header>
    <CatalogEditor :key="id" :id="id" />
  </div>
</template>
