<script setup lang="ts">
import { longDate, percent, tone } from '~/shared/utils/format'
import type { Lot } from '~/features/portfolio/utils/investment-performance'
import type { Position } from '~/shared/domain/portfolio-data'

const { money } = usePortfolioCurrency()

const props = defineProps<{ position: Position; lots: Lot[] }>()
const { refreshBackend } = usePortfolio()
const loadingValuation = ref(false)
const missingValuationFields = computed(() =>
  props.lots.some((lot) => lot.unrealizedProfit === undefined || lot.returnPct === undefined),
)

async function loadValuation() {
  if (loadingValuation.value) return
  loadingValuation.value = true
  try {
    await refreshBackend()
  } finally {
    loadingValuation.value = false
  }
}

watch(
  missingValuationFields,
  (missing) => {
    if (missing && import.meta.client) void loadValuation()
  },
  { immediate: true },
)

const quantityFormat = new Intl.NumberFormat('de-DE', { maximumFractionDigits: 10 })

function unitPrice(value: number) {
  return money(value, value > 0 && value < 0.01 ? 8 : 2)
}
</script>

<template>
  <section class="surface purchase-lots" aria-labelledby="purchase-lots-title">
    <header class="surface-heading">
      <div>
        <h2 id="purchase-lots-title">Offene Zukäufe</h2>
        <p>Reststückzahl je Kauf nach FIFO. Kaufgebühren sind im Einstand enthalten.</p>
        <p v-if="position.asset.valuationKind && position.asset.priceDate">
          {{ position.asset.valuationKind === 'MARKET' ? 'Bewertungskurs' : 'Letzter Buchungskurs' }}
          {{ unitPrice(position.asset.price) }} vom {{ longDate(position.asset.priceDate) }}
        </p>
      </div>
    </header>

    <UAlert
      v-if="position.basisComplete === false"
      color="warning"
      variant="subtle"
      title="Kaufhistorie unvollständig"
      description="Für die offenen Zukäufe fehlen Buchungen zum Einstand."
    />
    <p v-else-if="loadingValuation" class="empty-state" role="status">
      Die Bewertung der offenen Zukäufe wird aktualisiert …
    </p>
    <UAlert
      v-else-if="missingValuationFields"
      color="warning"
      variant="subtle"
      title="Bewertung der offenen Zukäufe ist noch nicht verfügbar"
    >
      <template #actions>
        <UButton size="sm" color="neutral" variant="outline" @click="loadValuation">Bewertung erneut laden</UButton>
      </template>
    </UAlert>
    <div
      v-else-if="lots.length"
      class="purchase-lots-scroll"
      tabindex="0"
      role="region"
      aria-label="Offene Zukäufe horizontal scrollen"
    >
      <p v-if="position.value === null" class="purchase-lots-note">Für Gewinn und Rendite fehlt ein Bewertungskurs.</p>
      <table class="data-table">
        <thead>
          <tr>
            <th scope="col">Kaufdatum</th>
            <th scope="col" class="numeric">Reststückzahl</th>
            <th scope="col" class="numeric">Einstand je Stück</th>
            <th scope="col" class="numeric">Gewinn/Verlust</th>
            <th scope="col" class="numeric">Rendite je Kauf</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(lot, index) in lots" :key="`${lot.date}-${index}`">
            <th scope="row">{{ longDate(lot.date) }}</th>
            <td class="numeric">{{ quantityFormat.format(lot.quantity) }}</td>
            <td class="numeric">{{ unitPrice(lot.unitCost) }}</td>
            <td class="numeric" :class="tone(lot.unrealizedProfit ?? null)">
              {{ money(lot.unrealizedProfit ?? null) }}
            </td>
            <td class="numeric" :class="tone(lot.returnPct ?? null)">{{ percent(lot.returnPct ?? null, 2, true) }}</td>
          </tr>
        </tbody>
      </table>
    </div>
    <p v-else class="empty-state">Für diese Position sind keine offenen Zukäufe erfasst.</p>
  </section>
</template>

<style scoped>
.purchase-lots {
  min-width: 0;
  padding: 18px;
}
.purchase-lots .surface-heading {
  margin-bottom: 12px;
}
.purchase-lots-scroll {
  overflow-x: auto;
}
.purchase-lots-note {
  color: var(--muted);
  font-size: 0.82rem;
  margin-bottom: 8px;
}
.purchase-lots .data-table {
  min-width: 590px;
}
.purchase-lots :is(th, td) {
  white-space: nowrap;
}
</style>
