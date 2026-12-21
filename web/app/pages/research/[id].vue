<script setup lang="ts">
import PriceAlertDialog from '~/features/price-alerts/components/PriceAlertDialog.vue'
import { tradesInCurrentUnits, withBrokerSplits } from '~/features/research/utils/splits'
import { pagePaths } from '~/shared/utils/page-paths'
import { numberFormat, percent, tone, longDate } from '~/shared/utils/format'
import { selectPeriod, type Period } from '~/features/research/utils/research'
import { fetchMarketQuotes, type MarketQuotes } from '~/features/research/api/research-backend'

const { baseCurrency, money } = usePortfolioCurrency()

const alertOpen = ref(false)
const route = useRoute()
const {
  catalogAssets: assets,
  positions,
  watchlist,
  toggleWatchlist,
  apiBase,
  serverSummary,
  backendRevision,
} = usePortfolio()
const asset = computed(() => assets.value.find((item) => item.id === route.params.id))
const marketInstrument = computed(() => asset.value?.id)
const position = computed(() => positions.value.find((item) => item.asset.id === asset.value?.id))
const isWatched = computed(() => Boolean(asset.value && watchlist.value.includes(asset.value.id)))
useSeoMeta({ title: () => `${asset.value?.name ?? 'Wertpapier'} | Stockify` })

const period = ref<Period>('6M')
const rawQuotes = shallowRef<MarketQuotes | null>(null)
const splits = computed(
  () => serverSummary.value?.assetResults.find((item) => item.instrumentId === marketInstrument.value)?.splits,
)
const marketQuotes = computed(() => withBrokerSplits(rawQuotes.value, splits.value))
const marketStatus = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')

watch(
  [marketInstrument, () => asset.value?.valuationSource, backendRevision],
  async ([id, valuationSource], _, onCleanup) => {
    rawQuotes.value = null
    marketStatus.value = id ? 'loading' : 'idle'
    if (!id || import.meta.server) return

    const controller = new AbortController()
    onCleanup(() => controller.abort())
    try {
      const result = await fetchMarketQuotes(
        apiBase,
        id,
        controller.signal,
        asset.value?.currency,
        valuationSource,
        asset.value?.priceCurrency || baseCurrency.value,
      )
      if (controller.signal.aborted) return
      rawQuotes.value = result
      marketStatus.value = 'ready'
    } catch {
      if (!controller.signal.aborted) marketStatus.value = 'error'
    }
  },
  { immediate: true },
)

const allQuotes = computed(() => marketQuotes.value?.points ?? [])
const marketSource = computed(() => marketQuotes.value?.source)
const quoteCurrency = computed(() => marketQuotes.value?.currency ?? asset.value?.priceCurrency ?? baseCurrency.value)
const {
  transactions: assetTransactions,
  status: ledgerStatus,
  reload: reloadLedger,
} = useLedgerEntries(() => (marketInstrument.value ? { instrumentId: marketInstrument.value } : undefined))
const chartTrades = computed(() => tradesInCurrentUnits(assetTransactions.value, splits.value))
const annualQuotes = computed(() => selectPeriod(allQuotes.value, '1Y'))
const annualLow = computed(() => annualQuotes.value.reduce((low, quote) => Math.min(low, quote.low), Infinity))
const annualHigh = computed(() => annualQuotes.value.reduce((high, quote) => Math.max(high, quote.high), -Infinity))
const rangePosition = computed(() => {
  const span = annualHigh.value - annualLow.value
  return asset.value && span > 0
    ? Math.max(
        0,
        Math.min(100, (((allQuotes.value.at(-1)?.close ?? asset.value.price) - annualLow.value) / span) * 100),
      )
    : 0
})

const quoteMoney = (value: number, decimals = 2) => money(value, decimals, quoteCurrency.value)
</script>

<template>
  <div v-if="asset" class="asset-page">
    <NuxtLink :to="pagePaths.research" class="catalog-link">
      <UIcon name="i-lucide-chevron-left" /> Wertpapierkatalog
    </NuxtLink>
    <header class="view-heading">
      <div class="detail-title">
        <span class="detail-mark" :style="{ '--asset-color': asset.color }">{{ asset.initials }}</span>
        <div>
          <h1>{{ asset.name }}</h1>
          <p class="view-subtitle">
            {{ [...new Set([asset.symbol, asset.isin, asset.category].filter(Boolean))].join(' · ') }}
          </p>
        </div>
      </div>
      <div class="detail-actions">
        <UButton icon="i-lucide-bell-plus" variant="outline" @click="alertOpen = true">Kursalarm</UButton>
        <UButton
          :variant="isWatched ? 'soft' : 'outline'"
          :color="isWatched ? 'primary' : 'neutral'"
          icon="i-lucide-star"
          :aria-pressed="isWatched"
          @click="toggleWatchlist(asset.id)"
        >
          {{ isWatched ? 'Auf der Watchlist' : 'Zur Watchlist hinzufügen' }}
        </UButton>
      </div>
    </header>

    <PriceAlertDialog
      v-if="alertOpen"
      :key="asset.id"
      :instrument-id="asset.id"
      :preferred-currency="quoteCurrency"
      @close="alertOpen = false"
      @saved="alertOpen = false"
    />

    <div v-if="asset.isin" class="import-notice">
      <PendingImports notice :isin="asset.isin" />
    </div>
    <div class="asset-details-grid">
      <ResearchPriceChart
        v-model:period="period"
        :asset="asset"
        :asset-transactions="chartTrades"
        :market-quotes="marketQuotes"
        :market-status="marketStatus"
        :quote-currency="quoteCurrency"
      />
      <div class="detail-side">
        <section class="surface info-card">
          <h2>Wertpapierdaten</h2>
          <dl class="fact-list">
            <div v-if="asset.sector !== '–'">
              <dt>Branche</dt>
              <dd>{{ asset.sector }}</dd>
            </div>
            <div v-if="asset.country !== '–'">
              <dt>Land / Region</dt>
              <dd>{{ asset.country }}</dd>
            </div>
            <div>
              <dt>Instrumentwährung</dt>
              <dd>{{ asset.currency }}</dd>
            </div>
          </dl>
          <div v-if="annualQuotes.length" class="annual-range">
            <p>52-Wochen-Spanne</p>
            <div
              class="range-gauge"
              role="img"
              :aria-label="`Spanne von ${quoteMoney(annualLow)} bis ${quoteMoney(annualHigh)}`"
            >
              <span :style="{ left: `${rangePosition}%` }" />
            </div>
            <div class="annual-labels">
              <span>{{ quoteMoney(annualLow) }}</span
              ><span>{{ quoteMoney(annualHigh) }}</span>
            </div>
          </div>
        </section>

        <section class="surface info-card">
          <h2>Deine Position</h2>
          <template v-if="position">
            <dl class="fact-list">
              <div>
                <dt>{{ position.basisComplete === false ? 'Bekannter Mindestbestand' : 'Stückzahl' }}</dt>
                <dd>{{ numberFormat(position.quantity, 8) }}</dd>
              </div>
              <div>
                <dt>Ø Einstandskurs</dt>
                <dd>
                  {{
                    money(position.averageCost, position.averageCost !== null && position.averageCost < 0.01 ? 8 : 2)
                  }}
                </dd>
              </div>
              <div>
                <dt>{{ position.asset.valuationKind === 'TRADE' ? 'Wert zum Buchungskurs' : 'Marktwert' }}</dt>
                <dd>{{ position.value == null ? 'Bewertung fehlt' : money(position.value) }}</dd>
              </div>
              <div>
                <dt>Unrealisiertes Ergebnis</dt>
                <dd :class="tone(position.profit)">
                  {{ money(position.profit) }}
                  <small v-if="position.returnPct !== null" class="position-return">{{
                    percent(position.returnPct, 2, true)
                  }}</small>
                </dd>
              </div>
              <div v-if="position.asset.valuationKind">
                <dt>Bewertung</dt>
                <dd>
                  {{ position.asset.valuationKind === 'MARKET' ? position.asset.valuationSource : 'Buchung' }} ·
                  {{ position.asset.priceDate ? longDate(position.asset.priceDate) : '–' }}
                </dd>
              </div>
              <div>
                <dt>Gewichtung</dt>
                <dd>{{ percent(position.weight) }}</dd>
              </div>
            </dl>
            <UButton size="sm" color="neutral" variant="outline" :to="pagePaths.positions">Portfolio ansehen</UButton>
          </template>
          <p v-else class="info-empty">Im gewählten Depot ist aktuell kein offener Bestand gebucht.</p>
        </section>
      </div>
    </div>

    <UAlert v-if="ledgerStatus === 'error'" color="error" title="Buchungen konnten nicht geladen werden">
      <template #actions><UButton size="sm" label="Erneut laden" @click="reloadLedger" /></template>
    </UAlert>
    <ResearchAssetInsights
      v-else
      :transactions="assetTransactions"
      :chart-trades="chartTrades"
      :asset="asset"
      :period="period"
      :quotes="allQuotes"
      :market-source="marketSource"
      :quote-currency="quoteCurrency"
      :api-base="apiBase"
    />

    <section class="surface info-card about-asset">
      <h2>Über das Wertpapier</h2>
      <p v-if="asset.description">{{ asset.description }}</p>
      <CatalogDetails :key="asset.id" :id="asset.id" />
    </section>
  </div>
  <div v-else class="surface empty-state research-missing">
    <UIcon name="i-lucide-search-x" />
    <h1>Wertpapier nicht gefunden</h1>
    <p>Das gewählte Depot enthält kein Wertpapier mit dieser Kennung.</p>
    <UButton color="neutral" variant="outline" :to="pagePaths.research">Zum Wertpapierkatalog</UButton>
  </div>
</template>

<style scoped>
.asset-page {
  min-width: 0;
}
.catalog-link {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin-bottom: 12px;
  color: var(--muted);
  font-size: 0.85rem;
  font-weight: 630;
}
.catalog-link:hover {
  color: var(--primary);
}
.detail-title {
  display: flex;
  align-items: center;
  gap: 13px;
}
.detail-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.detail-mark {
  display: grid;
  place-items: center;
  flex: 0 0 50px;
  width: 50px;
  height: 50px;
  border-radius: 12px;
  background: color-mix(in srgb, var(--asset-color), white 87%);
  color: color-mix(in srgb, var(--asset-color), #1b2038 28%);
  font-size: 0.91rem;
  font-weight: 750;
}
.import-notice:not(:empty) {
  margin-bottom: 18px;
}
.asset-details-grid {
  display: grid;
  grid-template-columns: minmax(0, 2.2fr) minmax(242px, 1fr);
  align-items: start;
  gap: 18px;
}
.detail-side {
  display: grid;
  gap: 16px;
}
.info-card {
  padding: 17px;
}
.info-card h2 {
  font-size: 1.03rem;
  font-weight: 720;
  letter-spacing: -0.022em;
}
.fact-list {
  display: grid;
  margin: 9px 0;
}
.fact-list > div {
  display: grid;
  grid-template-columns: 1fr auto;
  align-items: baseline;
  gap: 9px;
  padding: 9px 0;
  font-size: 0.84rem;
}
.fact-list > div + div {
  border-top: 1px solid var(--line);
}
.fact-list dt {
  color: var(--muted);
}
.fact-list dd {
  text-align: right;
  font-weight: 680;
  font-variant-numeric: tabular-nums;
}
.position-return {
  display: block;
  font-size: 0.75rem;
}
.annual-range {
  display: grid;
  gap: 8px;
  margin-top: 12px;
  font-size: 0.82rem;
}
.annual-range p {
  font-weight: 680;
}
.range-gauge {
  height: 6px;
  border-radius: 10px;
  background: linear-gradient(90deg, #f8d5db, #eee8ff, #bde8d9);
  position: relative;
}
.range-gauge span {
  position: absolute;
  width: 11px;
  height: 11px;
  top: 50%;
  border-radius: 50%;
  transform: translate(-50%, -50%);
  border: 2px solid white;
  background: var(--primary);
  box-shadow: 0 0 0 1px #6853df44;
}
.annual-labels {
  display: flex;
  justify-content: space-between;
  color: var(--muted);
  font-variant-numeric: tabular-nums;
}
.info-empty,
.about-asset p {
  margin-top: 8px;
  color: var(--muted);
  font-size: 0.9rem;
}
.about-asset {
  margin-top: 18px;
}
.research-missing {
  padding-block: 44px;
}
@media (max-width: 970px) {
  .asset-details-grid {
    grid-template-columns: 1fr;
  }
  .detail-side {
    grid-template-columns: 1fr 1fr;
  }
}
@media (max-width: 590px) {
  .detail-side {
    grid-template-columns: 1fr;
  }
}
</style>
