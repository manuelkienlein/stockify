<script setup lang="ts">
import type { ApiSummary } from '~/features/portfolio/api/portfolio-api-model'
import { staleFxRates, staleMarketPrices } from '~/features/portfolio/utils/display'

const props = defineProps<{ summary: ApiSummary }>()
const rates = computed(() => staleFxRates(props.summary))
const prices = computed(() => staleMarketPrices(props.summary))
</script>

<template>
  <details v-if="prices.length || rates.length" class="rounded-lg bg-amber-50 p-3 text-sm text-amber-950">
    <summary class="cursor-pointer font-medium">
      {{
        prices.length && rates.length
          ? 'Wertpapier- und Wechselkurse'
          : prices.length
            ? 'Wertpapierkurse'
            : 'Wechselkurse'
      }}
      älter als vier Tage
    </summary>
    <p class="mt-2">Der Depotwert berücksichtigt die letzten verfügbaren Kurse.</p>
    <ul class="mt-1 max-h-40 overflow-auto">
      <li v-for="rate in rates" :key="rate">Wechselkurs {{ rate }}</li>
      <li v-for="(price, index) in prices" :key="index">{{ price }}</li>
    </ul>
  </details>
</template>
