<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { chartColors } from '~/shared/domain/portfolio-data'
import { percent, tone } from '~/shared/utils/format'
import { decimalNumber } from '~/features/portfolio/api/portfolio-api-model'

const { money } = usePortfolioCurrency()

const { positions, marketValue, serverSummary } = usePortfolio()
const search = ref('')
const category = ref('Alle')
const sortKey = ref<'name' | 'quantity' | 'value' | 'returnPct' | 'weight'>('value')
const direction = ref(-1)
const allocationKey = ref<'category' | 'sector' | 'country'>('sector')
const groups = [
  { key: 'sector', title: 'Sektoren' },
  { key: 'category', title: 'Anlageformen' },
  { key: 'country', title: 'Regionen' },
] as const

const categories = computed(() => ['Alle', ...new Set(positions.value.map((position) => position.asset.category))])
const unrealized = computed(() => decimalNumber(serverSummary.value?.unrealizedProfit ?? null))
const incompleteHistory = computed(() => serverSummary.value?.realizedProfitComplete === false)

const visiblePositions = computed(() => {
  const query = search.value.trim().toLowerCase()
  return positions.value
    .filter(
      ({ asset }) =>
        (category.value === 'Alle' || asset.category === category.value) &&
        [asset.name, asset.symbol, asset.isin].some((value) => value.toLowerCase().includes(query)),
    )
    .sort((a, b) => {
      const key = sortKey.value
      return (
        direction.value *
        (key === 'name' ? a.asset.name.localeCompare(b.asset.name, 'de') : (a[key] ?? 0) - (b[key] ?? 0))
      )
    })
})

const allocations = computed(() => {
  const groups = new Map<string, number>()
  let gross = 0
  for (const { asset, value } of positions.value) {
    if (value === null || value <= 0) continue
    const key = asset[allocationKey.value]
    groups.set(key, (groups.get(key) ?? 0) + value)
    gross += value
  }
  return [...groups]
    .sort((a, b) => b[1] - a[1])
    .map(([name, value], index) => ({
      name,
      value,
      weight: (value / gross) * 100,
      color: chartColors[index % chartColors.length],
    }))
})

function changeSort(key: typeof sortKey.value) {
  direction.value = sortKey.value === key ? -direction.value : key === 'name' ? 1 : -1
  sortKey.value = key
}

function sortDirection(key: typeof sortKey.value) {
  return sortKey.value === key ? (direction.value > 0 ? 'ascending' : 'descending') : 'none'
}

const shareFormat = new Intl.NumberFormat('de-DE', { maximumFractionDigits: 10 })
</script>

<template>
  <div>
    <header class="view-heading">
      <div>
        <h1>Positionen</h1>
        <p class="view-subtitle">Bestände, Einstandskurse und Gewichtung im Depot.</p>
      </div>
      <UButton :to="pagePaths.newTransaction" icon="i-lucide-plus" label="Neue Transaktion" />
    </header>

    <UAlert
      v-if="incompleteHistory"
      icon="i-lucide-info"
      color="warning"
      variant="subtle"
      title="Kaufhistorie prüfen"
      description="Es gibt Verkäufe oder Splits ohne passenden Bestand. Ein älterer Export kann fehlende Buchungen ergänzen."
      class="mb-4"
    />

    <PortfolioValuationWarning v-if="serverSummary" :summary="serverSummary" class="mb-4" />
    <div class="position-metrics">
      <div class="surface position-metric">
        <span><UIcon name="i-lucide-wallet" /> Bewerteter Bestand</span><strong>{{ money(marketValue) }}</strong>
      </div>
      <div class="surface position-metric">
        <span><UIcon name="i-lucide-chart-no-axes-combined" /> Unrealisierter Ertrag</span
        ><strong :class="tone(unrealized)">{{ money(unrealized) }}</strong>
      </div>
      <div class="surface position-metric">
        <span><UIcon name="i-lucide-layers" /> Offene Positionen</span><strong>{{ positions.length }}</strong>
      </div>
    </div>

    <section class="surface holdings-card" aria-labelledby="holdings-title">
      <div class="surface-heading holdings-header">
        <div>
          <h2 id="holdings-title">Depotbestand</h2>
          <p>{{ visiblePositions.length }} von {{ positions.length }} Positionen · Einstand nach FIFO</p>
          <p v-if="search || category !== 'Alle'">Die Filter gelten nur für den Depotbestand.</p>
        </div>
        <div class="holdings-filters">
          <UInput
            v-model="search"
            type="search"
            icon="i-lucide-search"
            placeholder="Name, Ticker, ISIN"
            aria-label="Position suchen"
          />
          <USelect v-model="category" :items="categories" aria-label="Anlageform filtern" />
        </div>
      </div>
      <ResponsiveTable v-if="visiblePositions.length" class="holdings-scroll" label="Depotbestand" sortable>
        <table class="data-table row-cards">
          <thead>
            <tr>
              <th scope="col" :aria-sort="sortDirection('name')">
                <button @click="changeSort('name')">Wertpapier <UIcon name="i-lucide-arrow-up-down" /></button>
              </th>
              <th scope="col" class="numeric" :aria-sort="sortDirection('quantity')">
                <button @click="changeSort('quantity')">Stück <UIcon name="i-lucide-arrow-up-down" /></button>
              </th>
              <th scope="col" class="numeric">Ø Einstand</th>
              <th scope="col" class="numeric">Bewertungskurs</th>
              <th scope="col" class="numeric" :aria-sort="sortDirection('value')">
                <button @click="changeSort('value')">Bewerteter Bestand <UIcon name="i-lucide-arrow-up-down" /></button>
              </th>
              <th scope="col" class="numeric" :aria-sort="sortDirection('returnPct')">
                <button @click="changeSort('returnPct')">Unrealisiert <UIcon name="i-lucide-arrow-up-down" /></button>
              </th>
              <th scope="col" class="numeric" :aria-sort="sortDirection('weight')">
                <button @click="changeSort('weight')">
                  Anteil inkl. Konto <UIcon name="i-lucide-arrow-up-down" />
                </button>
              </th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="position in visiblePositions" :key="position.asset.id">
              <td>
                <NuxtLink class="holding-link" :to="pagePaths.researchInstrument(position.asset.id)">
                  <span class="symbol-tile" :style="{ '--asset-color': position.asset.color }">{{
                    position.asset.initials
                  }}</span>
                  <span
                    ><strong>{{ position.asset.name }}</strong
                    ><small>{{ position.asset.symbol }} · {{ position.asset.category }}</small></span
                  >
                </NuxtLink>
              </td>
              <td data-label="Stück" class="numeric">
                <span v-if="position.basisComplete === false" title="Bekannter Mindestbestand">≥ </span
                >{{ shareFormat.format(position.quantity) }}
              </td>
              <td data-label="Ø Einstand" class="numeric">{{ money(position.averageCost) }}</td>
              <td data-label="Bewertungskurs" class="numeric">
                <PortfolioQuote :asset="position.asset" detailed />
              </td>
              <td data-label="Marktwert" class="numeric">
                <strong>{{ money(position.value) }}</strong>
              </td>
              <td data-label="Unrealisiert" class="numeric" :class="tone(position.profit)">
                <strong>{{ percent(position.returnPct, 2, true) }}</strong
                ><small>{{ money(position.profit) }}</small>
              </td>
              <td data-label="Anteil inkl. Konto" class="numeric">{{ percent(position.weight, 1) }}</td>
            </tr>
          </tbody>
        </table>
      </ResponsiveTable>
      <p v-else class="empty-state">
        {{ positions.length ? 'Keine Positionen für diese Filter.' : 'Noch keine offenen Positionen.' }}
      </p>
    </section>

    <PortfolioPerformanceBreakdown class="position-result" />

    <section class="surface exposure-card" aria-labelledby="exposure-title">
      <div class="surface-heading">
        <div>
          <h2 id="exposure-title">Verteilung der Positionen</h2>
          <p>Positive Bestände, ohne Verrechnungskonto</p>
        </div>
        <div class="choice-bar" role="group" aria-label="Gruppierung der Positionen">
          <button
            v-for="group in groups"
            :key="group.key"
            :aria-pressed="allocationKey === group.key"
            @click="allocationKey = group.key"
          >
            {{ group.title }}
          </button>
        </div>
      </div>
      <ul v-if="allocations.length" class="exposure-list">
        <li v-for="group in allocations" :key="group.name">
          <span>{{ group.name }}</span>
          <div class="exposure-track" aria-hidden="true">
            <div :style="{ width: `${group.weight}%`, background: group.color }" />
          </div>
          <strong>{{ percent(group.weight, 1) }}</strong>
        </li>
      </ul>
      <p v-else class="empty-state">Noch keine Bestände für diese Auswertung.</p>
    </section>
  </div>
</template>

<style scoped>
.position-metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 17px;
}
.position-metric {
  padding: 18px;
}
.position-metric span {
  display: flex;
  align-items: center;
  gap: 7px;
  color: var(--muted);
  font-size: 13px;
}
.position-metric span [class*='iconify'] {
  color: var(--primary);
  font-size: 16px;
}
.position-metric strong {
  display: block;
  margin-top: 6px;
  font-size: clamp(18px, 2.4vw, 25px);
  letter-spacing: -0.05em;
}
.holdings-header {
  align-items: center;
  padding: 18px 19px;
}
.holdings-filters {
  display: flex;
  gap: 8px;
}
.holdings-scroll {
  overflow: auto;
  border-radius: 0 0 11px 11px;
}
.position-result {
  margin-top: 16px;
}
.data-table {
  min-width: 760px;
}
.data-table th button {
  display: inline-flex;
  gap: 3px;
  align-items: center;
}
.data-table th[aria-sort]:not([aria-sort='none']) button {
  color: var(--primary);
}
.data-table td small {
  display: block;
  color: var(--muted);
  font-size: 12px;
}
.holding-link {
  display: flex;
  gap: 9px;
  align-items: center;
  width: fit-content;
}
.holding-link:hover strong {
  color: var(--primary);
}
.exposure-card {
  margin-top: 16px;
  padding: 18px 19px;
}
.exposure-list {
  display: grid;
  gap: 12px;
  margin-top: 19px;
}
.exposure-list li {
  display: grid;
  grid-template-columns: minmax(78px, 0.7fr) minmax(0, 3fr) 54px;
  align-items: center;
  gap: 11px;
  font-size: 13px;
}
.exposure-list strong {
  justify-self: end;
  font-variant-numeric: tabular-nums;
}
.exposure-track {
  height: 7px;
  background: #f0f1f8;
  border-radius: 10px;
}
.exposure-track div {
  height: 100%;
  border-radius: inherit;
}
@media (max-width: 600px) {
  .position-metrics {
    gap: 6px;
  }
  .position-metric {
    padding: 8px;
  }
  .position-metric span {
    font-size: 11px;
  }
  .position-metric span [class*='iconify'] {
    display: none;
  }
  .position-metric strong {
    font-size: clamp(14px, 3.8vw, 18px);
    overflow-wrap: anywhere;
  }
  .holdings-header,
  .exposure-card .surface-heading {
    flex-direction: column;
    align-items: flex-start;
  }
  .holdings-filters {
    flex-wrap: wrap;
    width: 100%;
  }
  .holdings-filters > * {
    max-width: 100%;
  }
}
@media (max-width: 360px) {
  .position-metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .position-metric:first-child {
    grid-column: 1/-1;
  }
  .position-metric span {
    font-size: 0.8125rem;
    overflow-wrap: anywhere;
  }
}
</style>
