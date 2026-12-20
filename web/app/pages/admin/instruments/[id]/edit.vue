<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'

const route = useRoute()
const id = computed(() => String(route.params.id))
useSeoMeta({ title: 'Instrument bearbeiten | Stockify' })
</script>
<template>
  <div class="grid gap-4">
    <nav aria-label="Brotkrumen" class="flex flex-wrap items-center gap-2 text-sm text-muted">
      <NuxtLink class="hover:underline" :to="pagePaths.instruments">Instrumentenkatalog</NuxtLink>
      <UIcon name="i-lucide-chevron-right" />
      <span aria-current="page">Instrument bearbeiten</span>
    </nav>
    <CatalogEditor :key="id" :id="id" />
  </div>
</template>
