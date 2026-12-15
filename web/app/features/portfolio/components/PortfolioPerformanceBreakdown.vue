<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { percent, tone } from '~/shared/utils/format'
import { decimalNumber } from '~/features/portfolio/api/portfolio-api-model'

const { money } = usePortfolioCurrency()

const props = defineProps<{ compact?: boolean }>()
const { assets, investmentPerformance, dividends, totalProfit, serverSummary } = usePortfolio()
const status = ref<'all' | 'open' | 'closed'>('all')
const order = ref<'total' | 'realized' | 'unrealized' | 'returnPct'>('total')
const assetById = computed(() => new Map(assets.value.map((asset) => [asset.id, asset])))
const filters = [
  { label: 'Alle', value: 'all' },
  { label: 'Offen', value: 'open' },
  { label: 'Geschlossen', value: 'closed' },
] as const
const orders = [
  { label: 'Gesamtertrag', value: 'total' },
  { label: 'Realisiert', value: 'realized' },
  { label: 'Unrealisiert', value: 'unrealized' },
  { label: 'Ertrag in %', value: 'returnPct' },
]

const rows = computed(() =>
  [...investmentPerformance.value.values()].map((result) => ({
    ...result,
    asset: assetById.value.get(result.assetId)!,
  })),
)
const incomplete = computed(() => serverSummary.value?.realizedProfitComplete === false)
const realized = computed(() => decimalNumber(serverSummary.value?.realizedProfit ?? null))
const unrealized = computed(() => decimalNumber(serverSummary.value?.unrealizedProfit ?? null))
const taxPaid = computed(() =>
  serverSummary.value ? Number(serverSummary.value.taxPaid) - Number(serverSummary.value.taxRefunded) : null,
)
const visible = computed(() =>
  rows.value
    .filter(
      (result) =>
        status.value === 'all' ||
        (status.value === 'open' ? result.quantity !== 0 : result.quantity === 0 && result.realizations.length > 0),
    )
    .sort(
      (a, b) =>
        (b[order.value] ?? -Infinity) - (a[order.value] ?? -Infinity) || a.asset.name.localeCompare(b.asset.name, 'de'),
    ),
)
const metrics = computed(() => [
  {
    label: 'Realisierter Ertrag',
    value: realized.value,
    description: incomplete.value ? 'Belegter Anteil · Kaufhistorie unvollständig' : 'Ergebnis abgeschlossener Trades',
    icon: 'i-lucide-circle-check',
    color: 'var(--primary)',
  },
  {
    label: 'Unrealisierter Ertrag',
    value: unrealized.value,
    description: 'Ergebnis der offenen Bestände',
    icon: 'i-lucide-chart-no-axes-combined',
    color: '#236eae',
  },
  {
    label: 'Dividenden',
    value: dividends.value,
    description: 'Gebuchte Ausschüttungen vor Steuern',
    icon: 'i-lucide-coins',
    color: '#087c5d',
  },
  {
    label: 'Steuern netto',
    value: taxPaid.value === null ? null : -taxPaid.value,
    description: 'Erstattungen abzüglich Steuerabzügen',
    icon: 'i-lucide-receipt-text',
    color: '#a46628',
  },
])

function signedMoney(value: number | null) {
  if (value === null) return '–'
  return value >= 0.005 ? `+${money(value)}` : money(Math.abs(value) < 0.005 ? 0 : value)
}
</script>

<template>
  <section
    :id="props.compact ? undefined : 'results'"
    class="surface outcome-card"
    :aria-labelledby="props.compact ? 'outcome-overview-title' : 'outcome-title'"
  >
    <header class="surface-heading outcome-heading">
      <div>
        <h2 :id="props.compact ? 'outcome-overview-title' : 'outcome-title'">
          {{ props.compact ? 'Ertragsübersicht' : 'Ergebnis je Wertpapier' }}
        </h2>
        <p>{{ props.compact ? 'Seit der ersten Buchung' : 'Gesamtertrag aus offenen und geschlossenen Positionen' }}</p>
      </div>
      <div class="outcome-actions">
        <UButton v-if="props.compact" :to="pagePaths.positionResults" color="neutral" variant="outline" size="sm"
          >Je Wertpapier</UButton
        >
        <UButton :to="pagePaths.taxes" color="neutral" variant="outline" size="sm" icon="i-lucide-receipt-text"
          >Steuern</UButton
        >
      </div>
    </header>

    <div v-if="props.compact" class="outcome-metrics">
      <div v-for="metric in metrics" :key="metric.label" class="outcome-metric">
        <div class="outcome-label">
          <UIcon :name="metric.icon" :style="{ color: metric.color }" /> {{ metric.label }}
        </div>
        <strong :class="tone(metric.value)">{{ signedMoney(metric.value) }}</strong>
        <span>{{ metric.description }}</span>
      </div>
    </div>

    <template v-else>
      <div class="outcome-filters">
        <div class="choice-bar" role="group" aria-label="Positionsstatus filtern">
          <button
            v-for="filter in filters"
            :key="filter.value"
            type="button"
            :aria-pressed="status === filter.value"
            @click="status = filter.value"
          >
            {{ filter.label }}
          </button>
        </div>
        <USelect v-model="order" :items="orders" aria-label="Wertpapierergebnisse sortieren" />
      </div>
      <ResponsiveTable v-if="visible.length" class="outcome-scroll" label="Wertpapierergebnisse">
        <table class="data-table row-cards outcome-table">
          <thead>
            <tr>
              <th scope="col">Wertpapier</th>
              <th scope="col" class="numeric">Realisiert</th>
              <th scope="col" class="numeric">Unrealisiert</th>
              <th scope="col" class="numeric">Dividenden</th>
              <th scope="col" class="numeric">Steuern / sonst. Kosten</th>
              <th scope="col" class="numeric">Gesamt</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="result in visible" :key="result.assetId">
              <td>
                <NuxtLink class="outcome-asset" :to="pagePaths.researchInstrument(result.assetId)">
                  <span class="symbol-tile" :style="{ '--asset-color': result.asset.color }" aria-hidden="true">{{
                    result.asset.initials
                  }}</span>
                  <span
                    ><strong>{{ result.asset.name }}</strong
                    ><small
                      >{{ result.asset.symbol }} ·
                      {{
                        result.basisComplete === false
                          ? 'Kaufhistorie unvollständig'
                          : result.quantity
                            ? 'Offen'
                            : result.realizations.length
                              ? 'Geschlossen'
                              : 'Einzelbuchung'
                      }}</small
                    ></span
                  >
                </NuxtLink>
              </td>
              <td data-label="Realisiert" class="numeric" :class="tone(result.realized)">
                {{ signedMoney(result.realized) }}
              </td>
              <td data-label="Unrealisiert" class="numeric" :class="tone(result.unrealized)">
                {{ signedMoney(result.unrealized) }}
              </td>
              <td data-label="Dividenden" class="numeric">{{ money(result.dividends) }}</td>
              <td data-label="Steuern und sonstige Kosten" class="numeric">{{ money(result.taxes + result.fees) }}</td>
              <td data-label="Gesamt" class="numeric" :class="tone(result.total)">
                <strong>{{ signedMoney(result.total) }}</strong
                ><small>{{ result.returnPct === null ? '–' : percent(result.returnPct, 2, true) }}</small>
              </td>
            </tr>
          </tbody>
        </table>
      </ResponsiveTable>
      <p v-else class="empty-state">Keine Wertpapiere für diesen Filter.</p>
      <footer class="outcome-footer">
        <p>
          FIFO inklusive Handelsgebühren. Prozentwerte beziehen sich auf die Summe aller Käufe. Der Depotertrag
          berücksichtigt auch Buchungen ohne Wertpapierzuordnung.
        </p>
        <span
          >Depotertrag <strong :class="tone(totalProfit)">{{ signedMoney(totalProfit) }}</strong></span
        >
      </footer>
    </template>
  </section>
</template>

<style scoped>
.outcome-card {
  scroll-margin-top: 20px;
}
.outcome-heading {
  padding: 18px 19px 14px;
  align-items: center;
}
.outcome-actions,
.outcome-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.outcome-metrics {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  padding: 0 19px 16px;
}
.outcome-metric {
  padding: 8px 14px;
  border-left: 1px solid var(--line);
  min-width: 0;
}
.outcome-metric:first-child {
  padding-left: 0;
  border-left: 0;
}
.outcome-label {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--muted);
  font-size: 0.82rem;
  font-weight: 580;
}
.outcome-label :first-child {
  flex: none;
}
.outcome-metric strong {
  display: block;
  font-size: clamp(17px, 2.4vw, 23px);
  letter-spacing: -0.04em;
  font-variant-numeric: tabular-nums;
}
.outcome-metric > span {
  display: block;
  font-size: 0.76rem;
  color: var(--muted);
}
.outcome-filters {
  justify-content: space-between;
  padding: 0 19px 12px;
}
.outcome-scroll {
  position: relative;
  overflow: auto;
}
.outcome-table {
  min-width: 765px;
}
.outcome-table small {
  display: block;
  color: var(--muted);
  font-size: 0.75rem;
}
.outcome-asset {
  display: flex;
  align-items: center;
  gap: 9px;
  width: fit-content;
}
.outcome-asset:hover strong {
  color: var(--primary);
}
.outcome-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 12px;
  padding: 12px 19px;
  border-top: 1px solid var(--line);
  color: var(--muted);
  font-size: 0.79rem;
}
.outcome-footer p {
  max-width: 67ch;
}
.outcome-footer strong {
  margin-left: 4px;
  white-space: nowrap;
}
@media (max-width: 620px) {
  .outcome-heading {
    align-items: flex-start;
    flex-wrap: wrap;
  }
  .outcome-metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    row-gap: 9px;
  }
  .outcome-metric:nth-child(odd) {
    border-left: 0;
    padding-left: 0;
  }
}
</style>
