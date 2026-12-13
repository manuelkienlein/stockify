<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'

useSeoMeta({ title: 'Instrument anlegen | Stockify' })
</script>
<template>
  <div class="grid gap-4">
    <NuxtLink class="text-muted" :to="pagePaths.instruments">← Instrumentenkatalog</NuxtLink>
    <header class="view-heading"><h1>Instrument anlegen</h1></header>
    <CatalogEditor />
  </div>
</template>
