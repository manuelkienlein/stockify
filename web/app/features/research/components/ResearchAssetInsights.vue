<script setup lang="ts">
import { longDate, percent, tone } from '~/shared/utils/format'
import { cashMovement, compareTransactions, transactionLabels } from '~/shared/domain/portfolio-data'
import type { Asset, PricePoint, Transaction } from '~/shared/domain/portfolio-data'
import type { Period } from '~/features/research/utils/research'
import { fetchFinancialSeries, type FinancialSeries } from '~/features/research/api/research-backend'

const { money } = usePortfolioCurrency()

const props = defineProps<{
  transactions: Transaction[]
  chartTrades: Transaction[]
  asset: Asset
  period: Period
  quotes: PricePoint[]
  apiBase: string
  marketSource?: string
  quoteCurrency: string
}>()
const { investmentPerformance, positions } = usePortfolio()

const financialInstrument = computed(() => (props.asset.category === 'Aktie' ? props.asset.id : undefined))
const financialSeries = shallowRef<FinancialSeries[]>([])
const financialStatus = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const financialSourceKey = ref('')

watch(
  financialInstrument,
  async (id, _, onCleanup) => {
    financialSeries.value = []
    financialSourceKey.value = ''
    financialStatus.value = id ? 'loading' : 'idle'
    if (!id || import.meta.server) return

    const controller = new AbortController()
    onCleanup(() => controller.abort())
    try {
      const result = await fetchFinancialSeries(props.apiBase, id, controller.signal)
      if (controller.signal.aborted) return
      financialSeries.value = result
      financialSourceKey.value = result[0]?.key ?? ''
      financialStatus.value = 'ready'
    } catch {
      if (!controller.signal.aborted) financialStatus.value = 'error'
    }
  },
  { immediate: true },
)

const financialSelection = computed(() =>
  financialSeries.value.find((series) => series.key === financialSourceKey.value),
)
const tabs = computed(() => [
  { label: 'Depot & Ergebnis', value: 'portfolio', slot: 'portfolio', icon: 'i-lucide-briefcase-business' },
  { label: 'Dividenden', value: 'dividends', slot: 'dividends', icon: 'i-lucide-coins' },
  ...(props.quotes.length ? [{ label: 'Drawdown', value: 'risk', slot: 'risk', icon: 'i-lucide-trending-down' }] : []),
  ...(financialInstrument.value
    ? [{ label: 'Kennzahlen', value: 'fundamentals', slot: 'fundamentals', icon: 'i-lucide-table-2' }]
    : []),
  ...(position.value ? [{ label: 'Offene Zukäufe', value: 'lots', slot: 'lots', icon: 'i-lucide-layers' }] : []),
  { label: 'Buchungen', value: 'activity', slot: 'activity', icon: 'i-lucide-history' },
])

const assetActivity = computed(() => [...props.transactions].sort((a, b) => compareTransactions(b, a)))
const ledgerDate = computed(() =>
  props.transactions.reduce(
    (latest, row) => (row.date > latest ? row.date : latest),
    props.quotes.at(-1)?.date ?? props.asset.priceDate ?? '',
  ),
)
const performance = computed(() => investmentPerformance.value.get(props.asset.id))
const position = computed(() => positions.value.find((item) => item.asset.id === props.asset.id))
const realizations = computed(
  () => new Map(performance.value?.realizations.map((trade) => [trade.transactionId, trade.profit])),
)
const quantityFormat = new Intl.NumberFormat('de-DE', { maximumFractionDigits: 10 })

const resultParts = computed(() => {
  const result = performance.value
  if (!result) return []

  return [
    { label: 'Realisiert · FIFO', value: result.realized },
    { label: 'Unrealisiert · offener Bestand', value: result.unrealized },
    { label: 'Dividenden und Ausschüttungen', value: result.dividends },
    { label: 'Steuern netto', value: -result.taxes },
    { label: 'Weitere Gebühren', value: -result.fees },
  ]
})

function signedMoney(value: number | null) {
  if (value === null) return '–'
  return value > 0 ? `+${money(value)}` : money(value === 0 ? 0 : value)
}
</script>

<template>
  <section class="asset-insights" aria-label="Wertpapierdetails">
    <UTabs
      :key="asset.id"
      :items="tabs"
      :default-value="financialInstrument && !performance ? 'fundamentals' : 'portfolio'"
      variant="link"
      :ui="{ list: 'w-full overflow-x-auto', trigger: 'shrink-0 flex-none whitespace-nowrap', content: 'min-w-0 pt-3' }"
    >
      <template #portfolio>
        <div class="investment-grid">
          <ResearchAssetHoldings
            :asset="asset"
            :trades="chartTrades"
            :quotes="quotes"
            :period="period"
            :ledger-date="ledgerDate"
            :market-source="marketSource"
            :quote-currency="quoteCurrency"
          />

          <section class="surface insight-card">
            <header class="surface-heading insight-heading">
              <div>
                <h2>Persönliches Gesamtergebnis</h2>
                <p>Alle erfassten Buchungen für {{ asset.symbol }}</p>
              </div>
            </header>
            <template v-if="performance">
              <UAlert
                v-if="performance.basisComplete === false"
                class="mb-3"
                color="warning"
                variant="subtle"
                title="Kaufhistorie unvollständig"
                description="Die Berechnung zeigt nur belegte Handelsergebnisse."
              />
              <div class="result-top">
                <strong :class="tone(performance.total)">{{ signedMoney(performance.total) }}</strong>
                <span v-if="performance.returnPct !== null" :class="tone(performance.returnPct)">{{
                  percent(performance.returnPct, 2, true)
                }}</span>
              </div>
              <p v-if="performance.returnPct !== null" class="result-reference">
                Im Verhältnis zu {{ money(performance.buyCosts) }} Kaufaufwand, nicht annualisiert.
              </p>
              <dl class="result-parts">
                <div v-for="part in resultParts" :key="part.label">
                  <dt>{{ part.label }}</dt>
                  <dd :class="tone(part.value)">{{ signedMoney(part.value) }}</dd>
                </div>
              </dl>
              <p class="insight-caption">
                Handelsgebühren ({{ money(performance.tradeFees) }}) sind im realisierten und unrealisierten Ergebnis
                berücksichtigt.
              </p>
            </template>
            <p v-else class="empty-state">Für {{ asset.symbol }} sind noch keine Depotbuchungen erfasst.</p>
          </section>
        </div>
      </template>

      <template #dividends>
        <ResearchAssetDividends :asset="asset" :transactions="assetActivity" />
      </template>

      <template #fundamentals>
        <section class="surface insight-card">
          <header class="surface-heading insight-heading">
            <div>
              <h2>Unternehmenskennzahlen</h2>
              <p v-if="financialSelection">
                Berichtswährung {{ financialSelection.currency }} · {{ financialSelection.source }}
              </p>
            </div>
          </header>
          <p v-if="financialStatus === 'loading'" class="empty-state" role="status">
            Unternehmenskennzahlen werden geladen …
          </p>
          <p v-else-if="financialStatus === 'error'" class="empty-state" role="status">
            Die Unternehmenskennzahlen konnten nicht geladen werden.
          </p>
          <template v-else>
            <div v-if="financialSeries.length > 1" class="financial-controls">
              <label>
                Datenquelle und Währung
                <select v-model="financialSourceKey">
                  <option v-for="series in financialSeries" :key="series.key" :value="series.key">
                    {{ series.source }} · {{ series.currency }}
                  </option>
                </select>
              </label>
            </div>
            <ResearchCompanyMetrics :key="financialSelection?.key" :series="financialSelection" />
          </template>
        </section>
      </template>

      <template #risk>
        <ResearchAssetDrawdown :quotes="quotes" :market-source="marketSource" />
      </template>

      <template #lots>
        <ResearchAssetLots v-if="position" :position="position" :lots="performance?.openLots ?? []" />
      </template>

      <template #activity>
        <section class="surface activity-card">
          <header class="surface-heading insight-heading">
            <div>
              <h2>Transaktionshistorie</h2>
              <p>Alle Buchungen zu {{ asset.symbol }}, unabhängig vom Chart-Zeitraum.</p>
            </div>
            <span class="tag"
              >{{ assetActivity.length }} {{ assetActivity.length === 1 ? 'Buchung' : 'Buchungen' }}</span
            >
          </header>
          <div
            v-if="assetActivity.length"
            class="activity-scroll"
            tabindex="0"
            role="region"
            aria-label="Transaktionshistorie horizontal scrollen"
          >
            <table class="data-table">
              <thead>
                <tr>
                  <th>Datum</th>
                  <th>Buchung</th>
                  <th class="numeric">Stück</th>
                  <th class="numeric">Kurs</th>
                  <th class="numeric">Gebühr</th>
                  <th class="numeric">Cashflow</th>
                  <th class="numeric">Realisiert</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in assetActivity" :key="row.id">
                  <td>{{ longDate(row.date) }}</td>
                  <td>
                    <strong>{{ transactionLabels[row.type] }}</strong
                    ><span class="activity-line"
                      >{{ row.source }}<template v-if="row.note"> · {{ row.note }}</template></span
                    >
                  </td>
                  <td class="numeric">{{ row.quantity == null ? '–' : quantityFormat.format(row.quantity) }}</td>
                  <td class="numeric">{{ row.price == null ? '–' : money(row.price) }}</td>
                  <td class="numeric">{{ row.fee ? money(row.fee) : '–' }}</td>
                  <td class="numeric" :class="tone(cashMovement(row))">{{ signedMoney(cashMovement(row)) }}</td>
                  <td class="numeric" :class="tone(realizations.get(row.id) ?? 0)">
                    {{ realizations.has(row.id) ? signedMoney(realizations.get(row.id)!) : '–' }}
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else class="empty-state">Für {{ asset.symbol }} sind noch keine Transaktionen erfasst.</p>
        </section>
      </template>
    </UTabs>
  </section>
</template>

<style scoped>
.asset-insights {
  min-width: 0;
  margin-top: 21px;
}
.investment-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.65fr) minmax(275px, 1fr);
  gap: 16px;
}
.insight-card {
  min-width: 0;
  padding: 18px;
}
.insight-heading p {
  margin-top: 3px;
}
.insight-heading .tag {
  flex-shrink: 0;
}
.result-top {
  margin-top: 14px;
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 10px;
}
.result-top strong {
  font-size: clamp(1.35rem, 3vw, 2rem);
  letter-spacing: -0.05em;
  font-weight: 720;
  font-variant-numeric: tabular-nums;
}
.result-top span {
  font-size: 0.95rem;
  font-weight: 650;
}
.result-reference,
.insight-caption {
  color: var(--muted);
  font-size: 0.78rem;
}
.result-parts {
  margin-top: 12px;
}
.result-parts div {
  display: flex;
  justify-content: space-between;
  gap: 0.75rem;
  align-items: baseline;
  padding-block: 9px;
  border-top: 1px solid var(--line);
  font-size: 0.875rem;
}
.result-parts dt {
  color: var(--muted);
}
.result-parts dd {
  font-weight: 650;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.insight-caption {
  margin-top: 9px;
}
.activity-card {
  overflow: hidden;
}
.activity-card .insight-heading {
  padding: 18px;
}
.activity-scroll {
  overflow-x: auto;
}
.activity-scroll table {
  min-width: max-content;
}
.activity-line {
  display: block;
  color: var(--muted);
  font-size: 0.78rem;
}
.financial-controls {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 18px;
  margin: 14px 0;
}
.financial-controls label {
  display: grid;
  gap: 3px;
  color: var(--muted);
  font-size: 0.8rem;
}
.financial-controls select {
  padding: 5px 8px;
  border: 1px solid var(--line);
  border-radius: 6px;
  color: var(--ink);
}
@media (max-width: 900px) {
  .investment-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
@media (max-width: 460px) {
  .insight-card {
    padding: 13px;
  }
}
</style>
