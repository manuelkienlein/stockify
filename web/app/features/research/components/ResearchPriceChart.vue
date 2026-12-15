<script setup lang="ts">
import { withBrokerSplits } from '~/features/research/utils/splits'
import { longDate, percent, tone } from '~/shared/utils/format'
import { formatPercentagePoints, relativeReturn, selectPeriod, type Period } from '~/features/research/utils/research'
import { fetchMarketQuotes, type MarketQuotes } from '~/features/research/api/research-backend'
import { comparePricePerformance } from '~/features/research/utils/research-comparison'
import { priceChartOptions } from '~/features/research/utils/research-chart'
import type { Asset, Transaction } from '~/shared/domain/portfolio-data'

const { baseCurrency, money } = usePortfolioCurrency()

const props = defineProps<{
  asset: Asset
  assetTransactions: Transaction[]
  marketQuotes: MarketQuotes | null
  marketStatus: 'idle' | 'loading' | 'ready' | 'error'
  quoteCurrency: string
}>()
const period = defineModel<Period>('period', { required: true })
const { asset, assetTransactions, marketQuotes, quoteCurrency } = toRefs(props)
const { catalogAssets: assets, apiBase, serverSummary } = usePortfolio()
const marketInstrument = computed(() => asset.value.id)
const allQuotes = computed(() => marketQuotes.value?.points ?? [])
const quoteMoney = (value: number, decimals = 2) => money(value, decimals, quoteCurrency.value)
const mode = ref<'candle' | 'line'>('line')
const showHoldings = ref(true)
const showVolume = ref(false)
const showAverage = ref(false)
const startDate = ref('')
const endDate = ref('')
const dragRange = shallowRef<readonly [number, number] | null>(null)

const latestMarketQuote = computed(() => marketQuotes.value?.points.at(-1))
const headerQuote = computed(() => {
  const latest = latestMarketQuote.value
  const price = latest?.close ?? asset.value.price
  const currency = latest ? quoteCurrency.value : asset.value.priceCurrency
  if (!currency || !(price > 0)) return { label: 'Kein Kurs verfügbar', value: '–' }
  const source = latest ? (latest.source === 'MANUAL' ? 'Manueller Kurs' : 'Schlusskurs') : 'Katalogkurs'
  return { label: `${source} in ${currency}`, value: money(price, price < 0.01 ? 8 : 2, currency) }
})
const quoteTime = computed(() =>
  latestMarketQuote.value?.recordedAt
    ? new Intl.DateTimeFormat('de-DE', { timeStyle: 'short' }).format(new Date(latestMarketQuote.value.recordedAt))
    : undefined,
)
const quoteChange = computed(() => {
  const previous = marketQuotes.value?.points.at(-2)?.close
  return latestMarketQuote.value && previous ? (latestMarketQuote.value.close / previous - 1) * 100 : undefined
})
const quotes = computed(() => selectPeriod(allQuotes.value, period.value))
const comparisonId = ref<string>()
const comparisonOptions = computed(() =>
  assets.value
    .filter((item) => item.id !== marketInstrument.value)
    .map((item) => {
      const identifiers = [...new Set([item.symbol, item.isin].filter(Boolean))]
      return { value: item.id, label: [item.name, ...identifiers].join(' · ') }
    }),
)
const comparisonAsset = computed(() =>
  assets.value.find((item) => item.id === comparisonId.value && item.id !== marketInstrument.value),
)
const comparisonData = shallowRef<MarketQuotes | null>(null)
const comparisonQuotes = computed(() =>
  withBrokerSplits(
    comparisonData.value,
    serverSummary.value?.assetResults.find((item) => item.instrumentId === comparisonAsset.value?.id)?.splits,
  ),
)
const comparisonStatus = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')

watch(marketInstrument, () => {
  comparisonId.value = undefined
})
watch(comparisonAsset, async (instrument, _, onCleanup) => {
  comparisonData.value = null
  comparisonStatus.value = instrument ? 'loading' : 'idle'
  if (!instrument || import.meta.server) return

  const controller = new AbortController()
  onCleanup(() => controller.abort())
  try {
    const result = await fetchMarketQuotes(
      apiBase,
      instrument.id,
      controller.signal,
      instrument.currency,
      instrument.valuationSource,
      instrument.priceCurrency || baseCurrency.value,
    )
    if (controller.signal.aborted) return
    comparisonData.value = result
    comparisonStatus.value = 'ready'
  } catch {
    if (!controller.signal.aborted) comparisonStatus.value = 'error'
  }
})

const comparisonPoints = computed(() => comparePricePerformance(quotes.value, comparisonQuotes.value?.points ?? []))
const comparisonVisible = computed(() => comparisonPoints.value.length >= 2)
const comparisonStart = computed(() => comparisonPoints.value[0])
const comparisonEnd = computed(() => comparisonPoints.value.at(-1))
const comparisonCurrency = computed(() => comparisonQuotes.value?.currency)
const displayedQuotes = computed(() => {
  if (!comparisonVisible.value) return quotes.value
  const commonDates = new Set(comparisonPoints.value.map((point) => point.date))
  return quotes.value.filter((quote) => commonDates.has(quote.date))
})
const comparisonByDate = computed(() => new Map(comparisonQuotes.value?.points.map((point) => [point.date, point])))
const tableOpen = ref(false)
const splitAdjusted = computed(() =>
  [displayedQuotes.value, ...(comparisonVisible.value ? [comparisonQuotes.value?.points ?? []] : [])].some((series) =>
    series.some((point) => (point.splitFactor ?? 1) !== 1),
  ),
)
const canShowCandles = computed(() => quotes.value.some((quote) => quote.hasOhlc))
const canShowVolume = computed(() => displayedQuotes.value.some((quote) => quote.hasVolume))
const canShowHoldings = computed(() =>
  assetTransactions.value.some(
    (item) => (item.type === 'buy' || item.type === 'sell' || item.type === 'split') && Boolean(item.quantity),
  ),
)
const holdingsVisible = computed(() => showHoldings.value && canShowHoldings.value)
const volumeVisible = computed(() => showVolume.value && canShowVolume.value)
const priceGrid = computed(() => ({
  top: holdingsVisible.value ? 28 : 13,
  right: holdingsVisible.value ? 68 : 12,
  left: 67,
  bottom: volumeVisible.value ? 119 : 34,
}))
const chartDates = computed(() => displayedQuotes.value.map((point) => point.date))
const selectedRange = computed<readonly [number, number] | undefined>(() => {
  if (!startDate.value || !endDate.value) return undefined
  const first = startDate.value < endDate.value ? startDate.value : endDate.value
  const last = first === startDate.value ? endDate.value : startDate.value
  const dates = chartDates.value
  if (!comparisonVisible.value && (first < (dates[0] ?? '') || last > (dates.at(-1) ?? ''))) return undefined

  const start = dates.findIndex((date) => date >= first)
  const end = dates.findLastIndex((date) => date <= last)
  return start >= 0 && end >= start ? [start, end] : undefined
})
const measuredRange = computed(() => {
  if (comparisonVisible.value) return undefined
  const range = dragRange.value ?? selectedRange.value
  if (!range) return undefined
  const first = quotes.value[range[0]]
  const last = quotes.value[range[1]]
  if (!first || !last || first.close <= 0) return undefined

  const difference = last.close - first.close
  return { first, last, difference, change: (difference / first.close) * 100 }
})
const measuredComparison = computed(() => {
  if (!comparisonVisible.value) return undefined
  const range = dragRange.value ?? selectedRange.value
  if (!range) return undefined
  const first = comparisonPoints.value[range[0]]
  const last = comparisonPoints.value[range[1]]
  if (!first || !last) return undefined

  const primaryReturnPct = relativeReturn(last.primaryReturnPct, first.primaryReturnPct)
  const comparisonReturnPct = relativeReturn(last.comparisonReturnPct, first.comparisonReturnPct)
  return { first, last, primaryReturnPct, comparisonReturnPct }
})

function selectRange(range: readonly [number, number]) {
  startDate.value = chartDates.value[range[0]] ?? ''
  endDate.value = chartDates.value[range[1]] ?? ''
}

function setDragRange(range: readonly [number, number] | null) {
  dragRange.value = range
}

function clearSelection() {
  startDate.value = ''
  endDate.value = ''
  dragRange.value = null
}

function orderDates() {
  if (startDate.value && endDate.value && startDate.value > endDate.value) {
    ;[startDate.value, endDate.value] = [endDate.value, startDate.value]
  }
}

watch([period, marketInstrument], clearSelection)

const inChart = computed(() => new Set(chartDates.value))
const trades = computed(() =>
  !comparisonVisible.value && quoteCurrency.value === baseCurrency.value
    ? assetTransactions.value.filter(
        (item) => (item.type === 'buy' || item.type === 'sell') && inChart.value.has(item.date),
      )
    : [],
)
const chartChange = computed(() => {
  const start = quotes.value[0]?.close
  const end = quotes.value.at(-1)?.close
  return start && end ? (end / start - 1) * 100 : 0
})
const movingAverages = computed(() => {
  let total = 0
  return new Map(
    allQuotes.value.map((quote, index, input) => {
      total += quote.close
      if (index >= 20) total -= input[index - 20]?.close ?? 0
      return [quote.date, index >= 19 ? total / 20 : null]
    }),
  )
})

const chartOptions = computed(() =>
  priceChartOptions({
    currency: quoteCurrency.value,
    asset: asset.value,
    assetTransactions: assetTransactions.value,
    canShowCandles: canShowCandles.value,
    chartDates: chartDates.value,
    comparisonAsset: comparisonAsset.value,
    comparisonPoints: comparisonPoints.value,
    comparisonVisible: comparisonVisible.value,
    displayedQuotes: displayedQuotes.value,
    holdingsVisible: holdingsVisible.value,
    marketInstrument: marketInstrument.value,
    mode: mode.value,
    movingAverages: movingAverages.value,
    priceGrid: priceGrid.value,
    showAverage: showAverage.value,
    trades: trades.value,
    volumeVisible: volumeVisible.value,
  }),
)
</script>

<template>
  <section class="surface quote-card">
    <div class="quote-header">
      <div>
        <span class="quote-eyeline">{{ headerQuote.label }}</span>
        <div class="quote-value">
          <strong>{{ headerQuote.value }}</strong>
          <span v-if="quoteChange !== undefined" :class="['quote-change', tone(quoteChange)]">{{
            percent(quoteChange, 2, true)
          }}</span>
        </div>
        <p v-if="latestMarketQuote">
          {{ longDate(latestMarketQuote.date) }}<template v-if="quoteTime"> · {{ quoteTime }} Uhr</template> ·
          {{ latestMarketQuote.source === 'MANUAL' ? 'Manuell' : latestMarketQuote.source }}
          <span
            v-if="splitAdjusted"
            title="Kurse, Bestände und Handelsmarkierungen berücksichtigen Splits. Dividenden sind nicht eingerechnet."
          >
            · Splitbereinigt</span
          >
        </p>
        <p v-else-if="asset.priceDate">{{ longDate(asset.priceDate) }}</p>
      </div>
      <ResearchPeriodPicker v-if="allQuotes.length" v-model="period" />
    </div>

    <div v-if="quotes.length" class="quote-tools">
      <div v-if="!comparisonVisible && canShowCandles" class="quote-modes" role="group" aria-label="Diagrammtyp">
        <button type="button" :aria-pressed="mode === 'line'" @click="mode = 'line'">
          <UIcon name="i-lucide-chart-line" /> Linie
        </button>
        <button type="button" :aria-pressed="mode === 'candle'" @click="mode = 'candle'">
          <UIcon name="i-lucide-chart-candlestick" /> Kerzen
        </button>
      </div>
      <div class="quote-checks">
        <UCheckbox v-if="canShowHoldings" v-model="showHoldings" label="Bestand" />
        <UCheckbox v-if="canShowVolume" v-model="showVolume" label="Volumen" />
        <UCheckbox v-if="!comparisonVisible" v-model="showAverage" label="Gleitender Ø (20)" />
      </div>
      <span v-if="!comparisonVisible && quotes.length > 1" class="quote-period-change" :class="tone(chartChange)"
        >{{ percent(chartChange, 2, true) }} <span>im Zeitraum</span></span
      >
    </div>

    <div v-if="quotes.length > 1 && comparisonOptions.length" class="comparison-tools">
      <USelectMenu
        v-model="comparisonId"
        :items="comparisonOptions"
        value-key="value"
        :search-input="{ placeholder: 'Name, Ticker oder ISIN' }"
        placeholder="Wertpapier vergleichen"
        aria-label="Vergleichswertpapier wählen"
        icon="i-lucide-git-compare-arrows"
        class="comparison-select"
      >
        <template #empty>Kein Wertpapier gefunden.</template>
      </USelectMenu>
      <UButton
        v-if="comparisonId"
        variant="ghost"
        color="neutral"
        size="sm"
        icon="i-lucide-x"
        @click="comparisonId = undefined"
      >
        Vergleich entfernen
      </UButton>
    </div>
    <template v-if="comparisonAsset">
      <p v-if="comparisonStatus === 'loading'" class="comparison-note" role="status">
        Vergleichskurse werden geladen …
      </p>
      <p v-else-if="comparisonStatus === 'error'" class="comparison-note" role="status">
        Die Vergleichskurse konnten nicht geladen werden.
      </p>
      <p v-else-if="comparisonStatus === 'ready' && !comparisonVisible" class="comparison-note" role="status">
        {{
          comparisonQuotes
            ? 'Für den gewählten Zeitraum liegen weniger als zwei gemeinsame Kurstage vor.'
            : 'Für dieses Vergleichswertpapier sind keine historischen Kurse hinterlegt.'
        }}
      </p>
      <div
        v-else-if="comparisonVisible && comparisonStart && comparisonEnd"
        class="comparison-summary"
        aria-live="polite"
      >
        <div class="comparison-legend">
          <span
            ><i class="comparison-swatch" aria-hidden="true" />{{ asset.name }}
            <small v-if="comparisonCurrency !== quoteCurrency">{{ quoteCurrency }}</small>
            <strong :class="tone(comparisonEnd.primaryReturnPct)">{{
              percent(comparisonEnd.primaryReturnPct, 2, true)
            }}</strong></span
          >
          <span
            ><i class="comparison-swatch comparison-swatch-alternate" aria-hidden="true" />{{ comparisonAsset.name }}
            <small v-if="comparisonCurrency !== quoteCurrency">{{ comparisonCurrency }}</small>
            <strong :class="tone(comparisonEnd.comparisonReturnPct)">{{
              percent(comparisonEnd.comparisonReturnPct, 2, true)
            }}</strong></span
          >
        </div>
        <p class="comparison-note">
          {{ longDate(comparisonStart.date) }} bis {{ longDate(comparisonEnd.date) }} ·
          {{ comparisonPoints.length }} gemeinsame Kurstage · Kursentwicklung ab 0 % ohne Ausschüttungen
          <template v-if="comparisonCurrency !== quoteCurrency"> · ohne Währungsumrechnung</template>
        </p>
      </div>
    </template>

    <EChart
      v-if="quotes.length"
      :key="comparisonVisible ? 'comparison' : 'price'"
      :option="chartOptions"
      :height="374"
      :label="
        comparisonVisible
          ? `Kursentwicklung von ${asset.name} und ${comparisonAsset?.name} in Prozent`
          : holdingsVisible
            ? `Kursverlauf und Bestand von ${asset.name} mit separater Stückzahlachse`
            : `Kursverlauf von ${asset.name}`
      "
      :category-count="chartDates.length"
      :selected-range="selectedRange"
      :style="{ '--range-top': `${priceGrid.top}px`, '--range-bottom': `${priceGrid.bottom}px` }"
      @select-range="selectRange"
      @preview-range="setDragRange"
    />
    <p v-else-if="marketStatus === 'loading'" class="empty-state" role="status">Kursdaten werden geladen …</p>
    <p v-else-if="marketStatus === 'error'" class="empty-state" role="status">
      Die Kursdaten konnten nicht geladen werden.
    </p>
    <p v-else-if="!allQuotes.length" class="empty-state">
      Für dieses Wertpapier sind keine historischen Kurse hinterlegt.
    </p>
    <p v-else class="empty-state">Für diesen Zeitraum liegen keine Kursdaten vor.</p>

    <details
      v-if="displayedQuotes.length"
      class="mt-4 text-sm"
      @toggle="tableOpen = ($event.target as HTMLDetailsElement).open"
    >
      <summary class="cursor-pointer font-medium text-primary">
        Kurse als Tabelle · {{ displayedQuotes.length }} {{ displayedQuotes.length === 1 ? 'Kurstag' : 'Kurstage' }}
      </summary>
      <div v-if="tableOpen" class="mt-2 max-h-80 overflow-auto" tabindex="0" role="region" aria-label="Kurstabelle">
        <table class="data-table">
          <thead>
            <tr>
              <th scope="col">Datum</th>
              <th scope="col">{{ asset.name }} · {{ quoteCurrency }}</th>
              <th v-if="comparisonVisible" scope="col">{{ comparisonAsset?.name }} · {{ comparisonCurrency }}</th>
              <th scope="col">Quelle</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="quote in displayedQuotes" :key="quote.date">
              <th scope="row">{{ longDate(quote.date) }}</th>
              <td>{{ quote.close.toLocaleString('de-DE', { maximumFractionDigits: 10 }) }}</td>
              <td v-if="comparisonVisible">
                {{ comparisonByDate.get(quote.date)?.close.toLocaleString('de-DE', { maximumFractionDigits: 10 }) }}
              </td>
              <td>
                {{ quote.source || '–'
                }}<template v-if="comparisonVisible"> / {{ comparisonByDate.get(quote.date)?.source || '–' }}</template>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </details>
    <section v-if="chartDates.length > 1" class="range-measure" aria-labelledby="range-measure-title">
      <div class="range-heading">
        <h2 id="range-measure-title"><UIcon name="i-lucide-ruler" /> Zeitraum messen</h2>
        <UButton
          v-if="startDate || endDate"
          size="xs"
          color="neutral"
          variant="ghost"
          icon="i-lucide-x"
          @click="clearSelection"
          >Auswahl löschen</UButton
        >
      </div>
      <div v-if="measuredComparison && comparisonAsset" class="range-results">
        <span
          >{{ asset.name }}
          <strong :class="tone(measuredComparison.primaryReturnPct)">{{
            percent(measuredComparison.primaryReturnPct, 2, true)
          }}</strong></span
        >
        <span
          >{{ comparisonAsset.name }}
          <strong :class="tone(measuredComparison.comparisonReturnPct)">{{
            percent(measuredComparison.comparisonReturnPct, 2, true)
          }}</strong></span
        >
        <span
          >{{ formatPercentagePoints(measuredComparison.primaryReturnPct - measuredComparison.comparisonReturnPct) }}
          <small>Differenz für {{ asset.name }}</small></span
        >
        <small class="measured-dates"
          >{{ longDate(measuredComparison.first.date) }} bis {{ longDate(measuredComparison.last.date) }}</small
        >
      </div>
      <div v-else-if="measuredRange" class="range-results">
        <span class="range-change" :class="tone(measuredRange.difference)">
          {{ percent(measuredRange.change, 2, true) }} <small>relative Kursänderung</small>
        </span>
        <span :class="tone(measuredRange.difference)">
          {{ measuredRange.difference > 0 ? '+' : '' }}{{ quoteMoney(measuredRange.difference) }}
          <small>je Anteil</small>
        </span>
        <span class="range-closes">
          {{ quoteMoney(measuredRange.first.close) }} <UIcon name="i-lucide-arrow-right" />
          {{ quoteMoney(measuredRange.last.close) }}
          <small>Schlusskurse</small>
        </span>
        <small class="measured-dates"
          >{{ longDate(measuredRange.first.date) }} bis {{ longDate(measuredRange.last.date) }}</small
        >
      </div>
      <p v-else class="range-hint">Ziehe im Chart von einem Tag zum anderen oder wähle beide Daten aus.</p>
      <p role="status" class="sr-only">
        <template v-if="!dragRange && measuredComparison && comparisonAsset">
          {{ asset.name }} {{ percent(measuredComparison.primaryReturnPct, 2, true) }}, {{ comparisonAsset.name }}
          {{ percent(measuredComparison.comparisonReturnPct, 2, true) }}, von
          {{ longDate(measuredComparison.first.date) }} bis {{ longDate(measuredComparison.last.date) }}.
        </template>
        <template v-else-if="!dragRange && measuredRange"
          >Kursänderung {{ percent(measuredRange.change, 2, true) }} von {{ longDate(measuredRange.first.date) }} bis
          {{ longDate(measuredRange.last.date) }}.</template
        >
      </p>
      <div class="range-fields">
        <label>
          <span>Startdatum</span>
          <input v-model="startDate" :min="chartDates[0]" :max="chartDates.at(-1)" type="date" @change="orderDates" />
        </label>
        <label>
          <span>Enddatum</span>
          <input v-model="endDate" :min="chartDates[0]" :max="chartDates.at(-1)" type="date" @change="orderDates" />
        </label>
        <small v-if="startDate && endDate && !measuredRange && !measuredComparison"
          >Für diese Daten sind im angezeigten Zeitraum keine Kurse verfügbar.</small
        >
      </div>
    </section>
  </section>
</template>

<style scoped>
.quote-card {
  min-width: 0;
  padding: 18px 17px 10px;
}
.quote-header {
  display: flex;
  flex-wrap: wrap;
  align-items: start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
}
.quote-eyeline {
  color: var(--muted);
  font-size: 0.83rem;
  font-weight: 650;
}
.quote-value {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 12px;
  margin: 4px 0;
}
.quote-value strong {
  color: var(--ink);
  font-size: clamp(1.6rem, 3.2vw, 2.4rem);
  line-height: 1.15;
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.055em;
}
.quote-change,
.quote-period-change {
  font-size: 0.8rem;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.quote-period-change {
  margin-left: auto;
}
.quote-period-change > span,
.quote-header p {
  color: var(--muted);
  font-weight: 500;
  font-size: 0.79rem;
}
.quote-tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 14px;
  padding: 9px 0 5px;
  border-top: 1px solid var(--line);
}
.quote-checks,
.quote-modes {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.quote-modes {
  gap: 2px;
  padding: 2px;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: #f7f8fb;
}
.quote-modes button {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 7px;
  color: var(--muted);
  font-size: 0.78rem;
  font-weight: 650;
  border-radius: 6px;
}
.quote-modes button[aria-pressed='true'] {
  color: var(--primary);
  background: white;
  box-shadow: 0 1px 3px #15213a18;
}
.comparison-tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 5px 8px;
  padding: 6px 0;
}
.comparison-select {
  width: min(100%, 340px);
}
.comparison-summary {
  display: grid;
  gap: 4px;
  padding: 5px 0;
}
.comparison-legend {
  display: flex;
  flex-wrap: wrap;
  column-gap: 16px;
  row-gap: 6px;
  color: var(--ink);
  font-size: 0.82rem;
}
.comparison-legend span {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px;
}
.comparison-legend small {
  color: var(--muted);
  font-size: 0.75rem;
}
.comparison-legend strong {
  font-variant-numeric: tabular-nums;
}
.comparison-swatch {
  display: inline-block;
  flex: 0 0 14px;
  align-self: center;
  border-top: 2px solid #6548ec;
}
.comparison-swatch-alternate {
  border-color: #3469ad;
  border-top-style: dashed;
}
.comparison-note {
  color: var(--muted);
  font-size: 0.79rem;
}
.range-measure {
  margin: 6px 0;
  padding: 12px 13px;
  border: 1px solid #eae5fb;
  border-radius: 9px;
  background: #f9f8ff;
}
.range-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 0.5rem;
  min-height: 26px;
}
.range-heading h2 {
  display: flex;
  align-items: center;
  gap: 0.43rem;
  color: var(--ink);
  font-size: 0.88rem;
  font-weight: 680;
}
.range-heading h2 .iconify {
  color: var(--primary);
}
.range-hint {
  margin: 4px 0 9px;
  color: var(--muted);
  font-size: 0.84rem;
}
.range-results {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 0.25rem 1rem;
  margin: 3px 0 8px;
  color: var(--ink);
  font-size: 0.9rem;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
}
.range-results small {
  color: var(--muted);
  font-size: 0.77rem;
  font-weight: 500;
}
.range-results .measured-dates {
  flex-basis: 100%;
}
.range-change {
  font-size: 1rem;
}
.range-closes .iconify {
  vertical-align: middle;
  color: var(--muted);
}
.range-fields {
  display: flex;
  flex-wrap: wrap;
  gap: 0.55rem 0.85rem;
  align-items: center;
}
.range-fields label {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.35rem;
  color: var(--muted);
  font-size: 0.78rem;
  font-weight: 600;
}
.range-fields input {
  min-width: 0;
  padding: 3px 6px;
  border: 1px solid var(--line);
  border-radius: 5px;
  background: #fff;
  color: var(--ink);
  font-size: 0.8rem;
  font-weight: 500;
}
.range-fields > small {
  color: var(--muted);
  font-size: 0.78rem;
}
@media (max-width: 590px) {
  .quote-card {
    padding-inline: 12px;
  }
  .quote-period-change {
    margin-left: 0;
  }
}
</style>
