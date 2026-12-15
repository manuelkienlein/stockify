<script setup lang="ts">
import type { Asset } from '~/shared/domain/portfolio-data'
import { valuationDisplay } from '~/features/portfolio/utils/display'
import { longDate } from '~/shared/utils/format'
const { baseCurrency } = usePortfolioCurrency()
const props = defineProps<{ asset: Asset; detailed?: boolean }>()
const quote = computed(() => valuationDisplay(props.asset, baseCurrency.value))
</script>
<template>
  <span>{{ quote.value }}</span>
  <small v-if="quote.detail">{{ quote.detail }}</small>
  <small v-if="detailed && asset.valuationFx">
    {{ asset.valuationFx.originalPrice }} {{ asset.valuationFx.currency }} · {{ asset.valuationFx.exchangeRate }}
    {{ baseCurrency }} je Einheit<br />
    {{ asset.valuationFx.source }} · {{ longDate(asset.valuationFx.rateDate) }}
  </small>
</template>
<style scoped>
small {
  display: block;
  color: var(--muted);
  font-size: 0.78rem;
  margin-top: 0.2rem;
  white-space: normal;
  overflow-wrap: anywhere;
}
</style>
