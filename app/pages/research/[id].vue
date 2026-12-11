<script setup lang="ts">
import type { EChartsOption } from 'echarts'
import { longDate, money, numberFormat, percent, tone } from '~/utils/format'
import { buildHoldingHistory } from '~/utils/investment-performance'
import { chartDate, chartPercent, formatPercentagePoints, relativeReturn, researchColors as colors, selectPeriod, type Period } from '~/utils/research'
import { fetchMarketQuotes, type MarketQuotes } from '~/utils/research-backend'
import { comparePricePerformance } from '~/utils/research-comparison'

const route = useRoute()
const { catalogAssets: assets, positions, transactions, watchlist, toggleWatchlist, apiBase } = usePortfolio()
const asset = computed(() => assets.value.find(item => item.id === route.params.id))
const marketInstrument = computed(() => asset.value?.id)
const position = computed(() => positions.value.find(item => item.asset.id === asset.value?.id))
const isWatched = computed(() => Boolean(asset.value && watchlist.value.includes(asset.value.id)))
useSeoMeta({ title: () => `${asset.value?.name ?? 'Wertpapier'} | Stockify` })

const period = ref<Period>('6M')
const mode = ref<'candle' | 'line'>('line')
const showHoldings = ref(true)
const showVolume = ref(false)
const showAverage = ref(false)
const startDate = ref('')
const endDate = ref('')
const dragRange = shallowRef<readonly [number, number] | null>(null)

const marketQuotes = shallowRef<MarketQuotes | null>(null)
const marketStatus = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')

watch([marketInstrument, () => asset.value?.valuationSource], async ([id, valuationSource], _, onCleanup) => {
  marketQuotes.value = null
  marketStatus.value = id ? 'loading' : 'idle'
  if (!id || import.meta.server) return

  const controller = new AbortController()
  onCleanup(() => controller.abort())
  try {
    const result = await fetchMarketQuotes(apiBase, id, controller.signal, asset.value?.currency, valuationSource, asset.value?.priceCurrency || 'EUR')
    if (controller.signal.aborted) return
    marketQuotes.value = result
    marketStatus.value = 'ready'
  } catch {
    if (!controller.signal.aborted) marketStatus.value = 'error'
  }
}, { immediate: true })

const allQuotes = computed(() => marketQuotes.value?.points ?? [])
const marketSource = computed(() => marketQuotes.value?.source)
const quoteCurrency = computed(() => marketQuotes.value?.currency ?? asset.value?.priceCurrency ?? 'EUR')
const latestMarketQuote = computed(() => marketQuotes.value?.points.at(-1))
const quotePrice = computed(() => latestMarketQuote.value?.close ?? asset.value?.price ?? 0)
const quoteTime = computed(() => latestMarketQuote.value?.recordedAt
  ? new Intl.DateTimeFormat('de-DE', { timeStyle: 'short' }).format(new Date(latestMarketQuote.value.recordedAt))
  : undefined)
const quoteChange = computed(() => {
  const previous = marketQuotes.value?.points.at(-2)?.close
  return latestMarketQuote.value && previous ? (latestMarketQuote.value.close / previous - 1) * 100 : undefined
})
const quotes = computed(() => selectPeriod(allQuotes.value, period.value))
const comparisonId = ref<string>()
const comparisonOptions = computed(() => assets.value.filter(item => item.id !== marketInstrument.value).map(item => {
  const identifiers = [...new Set([item.symbol, item.isin].filter(Boolean))]
  return { value: item.id, label: [item.name, ...identifiers].join(' · ') }
}))
const comparisonAsset = computed(() => assets.value.find(item => item.id === comparisonId.value && item.id !== marketInstrument.value))
const comparisonQuotes = shallowRef<MarketQuotes | null>(null)
const comparisonStatus = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')

watch(marketInstrument, () => { comparisonId.value = undefined })
watch(comparisonAsset, async (instrument, _, onCleanup) => {
  comparisonQuotes.value = null
  comparisonStatus.value = instrument ? 'loading' : 'idle'
  if (!instrument || import.meta.server) return

  const controller = new AbortController()
  onCleanup(() => controller.abort())
  try {
    const result = await fetchMarketQuotes(apiBase, instrument.id, controller.signal, instrument.currency, instrument.valuationSource, instrument.priceCurrency || 'EUR')
    if (controller.signal.aborted) return
    comparisonQuotes.value = result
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
  const commonDates = new Set(comparisonPoints.value.map(point => point.date))
  return quotes.value.filter(quote => commonDates.has(quote.date))
})
const canShowCandles = computed(() => quotes.value.some(quote => quote.hasOhlc))
const canShowVolume = computed(() => displayedQuotes.value.some(quote => quote.hasVolume))
const assetTransactions = computed(() => transactions.value.filter(item => item.assetId === marketInstrument.value))
const canShowHoldings = computed(() => assetTransactions.value.some(item =>
  (item.type === 'buy' || item.type === 'sell' || item.type === 'split') && Boolean(item.quantity),
))
const holdingsVisible = computed(() => showHoldings.value && canShowHoldings.value)
const volumeVisible = computed(() => showVolume.value && canShowVolume.value)
const priceGrid = computed(() => ({
  top: holdingsVisible.value ? 28 : 13,
  right: holdingsVisible.value ? 68 : 12,
  left: 67,
  bottom: volumeVisible.value ? 119 : 34,
}))
const annualQuotes = computed(() => selectPeriod(allQuotes.value, '1Y'))
const chartDates = computed(() => displayedQuotes.value.map(point => point.date))
const selectedRange = computed<readonly [number, number] | undefined>(() => {
  if (!startDate.value || !endDate.value) return undefined
  const first = startDate.value < endDate.value ? startDate.value : endDate.value
  const last = first === startDate.value ? endDate.value : startDate.value
  const dates = chartDates.value
  if (!comparisonVisible.value && (first < (dates[0] ?? '') || last > (dates.at(-1) ?? ''))) return undefined

  const start = dates.findIndex(date => date >= first)
  const end = dates.findLastIndex(date => date <= last)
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
    [startDate.value, endDate.value] = [endDate.value, startDate.value]
  }
}

watch([period, marketInstrument], clearSelection)

const inChart = computed(() => new Set(chartDates.value))
const trades = computed(() => !comparisonVisible.value && quoteCurrency.value === 'EUR' ? assetTransactions.value.filter(item =>
  (item.type === 'buy' || item.type === 'sell') && inChart.value.has(item.date),
) : [])
const annualLow = computed(() => annualQuotes.value.reduce((low, quote) => Math.min(low, quote.low), Infinity))
const annualHigh = computed(() => annualQuotes.value.reduce((high, quote) => Math.max(high, quote.high), -Infinity))
const chartChange = computed(() => {
  const start = quotes.value[0]?.close
  const end = quotes.value.at(-1)?.close
  return start && end ? (end / start - 1) * 100 : 0
})
const rangePosition = computed(() => {
  const span = annualHigh.value - annualLow.value
  return asset.value && span > 0
    ? Math.max(0, Math.min(100, (asset.value.price - annualLow.value) / span * 100))
    : 0
})

const movingAverages = computed(() => {
  let total = 0
  return new Map(allQuotes.value.map((quote, index, input) => {
    total += quote.close
    if (index >= 20) total -= input[index - 20]?.close ?? 0
    return [quote.date, index >= 19 ? total / 20 : null]
  }))
})

const quoteMoney = (value: number, decimals = 2) => money(value, decimals, quoteCurrency.value)
const currencyFormatter = (value: unknown) => typeof value === 'number' ? quoteMoney(value) : '–'
const compactVolume = new Intl.NumberFormat('de-DE', { notation: 'compact', maximumFractionDigits: 1 })
const compactHoldings = new Intl.NumberFormat('de-DE', { notation: 'compact', maximumSignificantDigits: 4 })
const holdingQuantity = new Intl.NumberFormat('de-DE', { maximumFractionDigits: 10 })
const comparisonLineColor = '#3469ad'

const chartOptions = computed<EChartsOption>(() => {
  const prices = displayedQuotes.value
  const dates = chartDates.value
  const commonAxis = {
    type: 'category' as const, data: dates,
    axisLine: { lineStyle: { color: colors.grid } }, axisTick: { show: false },
  }
  const dateLabels = { hideOverlap: true, color: colors.label, formatter: chartDate }
  const series: NonNullable<EChartsOption['series']> = []
  const instrument = marketInstrument.value

  if (comparisonVisible.value) {
    series.push({
      type: 'line', name: asset.value?.name, showSymbol: false,
      data: comparisonPoints.value.map(point => point.primaryReturnPct),
      lineStyle: { color: colors.portfolio, width: 2.4 },
      itemStyle: { color: colors.portfolio },
      tooltip: { valueFormatter: chartPercent },
      markLine: { silent: true, symbol: 'none', label: { show: false }, lineStyle: { color: colors.label, opacity: .45 }, data: [{ yAxis: 0 }] },
    }, {
      type: 'line', name: comparisonAsset.value?.name, showSymbol: false,
      data: comparisonPoints.value.map(point => point.comparisonReturnPct),
      lineStyle: { color: comparisonLineColor, width: 2.4, type: 'dashed' },
      itemStyle: { color: comparisonLineColor },
      tooltip: { valueFormatter: chartPercent },
    })
  } else if (mode.value === 'candle' && canShowCandles.value) {
    series.push({
      type: 'candlestick', name: 'Kurs', data: prices.map(quote => quote.hasOhlc ? [quote.open, quote.close, quote.low, quote.high] : [null, null, null, null]),
      dimensions: ['Eröffnung', 'Schluss', 'Tief', 'Hoch'],
      itemStyle: { color: '#199d80', color0: '#e17d87', borderColor: '#199d80', borderColor0: '#e17d87' },
      tooltip: { valueFormatter: currencyFormatter },
    })
    const closeOnly = prices.filter(quote => !quote.hasOhlc)
    if (closeOnly.length) {
      series.push({
        type: 'scatter', name: 'Einzelkurs', data: closeOnly.map(quote => [quote.date, quote.close]),
        symbolSize: 6, itemStyle: { color: colors.portfolio }, tooltip: { valueFormatter: currencyFormatter },
      })
    }
  } else {
    series.push({
      type: 'line', name: 'Schlusskurs', data: prices.map(quote => quote.close), showSymbol: prices.length === 1,
      lineStyle: { color: colors.portfolio, width: 2.4 },
      itemStyle: { color: colors.portfolio },
      areaStyle: { color: { type: 'linear', x: 0, y: 0, x2: 0, y2: 1, colorStops: [
        { offset: 0, color: '#765cf333' }, { offset: 1, color: '#765cf306' },
      ] } },
      tooltip: { valueFormatter: currencyFormatter },
    })
  }

  if (holdingsVisible.value && instrument) {
    series.push({
      type: 'line', name: 'Bestand', yAxisIndex: 1, step: 'end', showSymbol: prices.length === 1,
      data: buildHoldingHistory(instrument, assetTransactions.value, prices).map(point => point.quantity),
      lineStyle: { color: colors.real, width: 2.2 },
      itemStyle: { color: colors.real },
      tooltip: { valueFormatter: value => typeof value === 'number' ? `${holdingQuantity.format(value)} Stück` : '–' },
    })
  }

  if (!comparisonVisible.value && showAverage.value) {
    series.push({
      type: 'line', name: 'Gleitender Ø · 20 Datenpunkte',
      data: dates.map(date => movingAverages.value.get(date) ?? null), showSymbol: false, connectNulls: false,
      lineStyle: { color: colors.inflation, width: 1.7, type: 'dashed' },
      itemStyle: { color: colors.inflation },
      tooltip: { valueFormatter: currencyFormatter },
    })
  }

  for (const type of ['buy', 'sell'] as const) {
    const items = trades.value.filter(trade => trade.type === type)
    if (!items.length) continue

    series.push({
      type: 'scatter', name: type === 'buy' ? 'Kauf' : 'Verkauf', symbol: 'diamond', symbolSize: 10,
      itemStyle: { color: type === 'buy' ? '#6548ec' : '#dd8a43', borderColor: 'white', borderWidth: 1.5 },
      data: items.map(trade => [trade.date, trade.price ?? (trade.quantity ? trade.amount / trade.quantity : null)]),
      tooltip: { valueFormatter: currencyFormatter },
      z: 5,
    })
  }

  if (volumeVisible.value) {
    series.push({
      type: 'bar', name: 'Volumen', xAxisIndex: 1, yAxisIndex: holdingsVisible.value ? 2 : 1, barMaxWidth: 10,
      data: prices.map(quote => ({
        value: quote.hasVolume ? quote.volume : null,
        itemStyle: { color: quote.hasOhlc && quote.close < quote.open ? '#f2c8ce' : '#bde7df' },
      })),
      tooltip: { valueFormatter: value => typeof value === 'number' ? numberFormat(value, 0) : '–' },
    })
  }

  return {
    animationDuration: 260,
    tooltip: { trigger: 'axis', confine: true, axisPointer: { type: 'cross' } },
    axisPointer: { link: [{ xAxisIndex: 'all' }] },
    grid: [
      priceGrid.value,
      ...(volumeVisible.value ? [{ height: 65, bottom: 34, right: priceGrid.value.right, left: priceGrid.value.left }] : []),
    ],
    xAxis: [
      { ...commonAxis, axisLabel: { ...dateLabels, show: !volumeVisible.value } },
      ...(volumeVisible.value ? [{ ...commonAxis, axisLabel: dateLabels, gridIndex: 1 }] : []),
    ],
    yAxis: [
      {
        type: 'value', position: 'left', scale: true,
        axisLabel: { color: colors.label, formatter: value => comparisonVisible.value ? chartPercent(value) : quoteMoney(value, 0) },
        splitLine: { lineStyle: { color: colors.grid, type: 'dashed' } },
      },
      ...(holdingsVisible.value ? [{
        type: 'value' as const, position: 'right' as const, name: 'Stück', splitNumber: 4,
        nameTextStyle: { color: colors.real },
        axisLabel: { color: colors.real, formatter: (value: number) => compactHoldings.format(value) },
        splitLine: { show: false },
      }] : []),
      ...(volumeVisible.value ? [{
        type: 'value' as const, position: 'left' as const, gridIndex: 1, splitNumber: 2, splitLine: { show: false },
        axisLabel: { color: colors.label, formatter: (value: number) => compactVolume.format(value) },
      }] : []),
    ],
    series,
  }
})
</script>

<template>
  <div v-if="asset" class="asset-page">
    <NuxtLink to="/research" class="catalog-link">
      <UIcon name="i-lucide-chevron-left" /> Wertpapierkatalog
    </NuxtLink>
    <header class="view-heading">
      <div class="detail-title">
        <span class="detail-mark" :style="{ '--asset-color': asset.color }">{{ asset.initials }}</span>
        <div>
          <h1>{{ asset.name }}</h1>
          <p class="view-subtitle">{{ [...new Set([asset.symbol, asset.isin, asset.category].filter(Boolean))].join(' · ') }}</p>
        </div>
      </div>
      <div class="detail-actions">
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

    <div class="asset-details-grid">
      <section class="surface quote-card">
        <div class="quote-header">
          <div>
            <span class="quote-eyeline">{{ !latestMarketQuote ? 'Letzter Buchungskurs in EUR' : latestMarketQuote.source === 'MANUAL' ? `Manueller Kurs in ${quoteCurrency}` : `Schlusskurs in ${quoteCurrency}` }}</span>
            <div class="quote-value">
              <strong>{{ quotePrice > 0 ? quoteMoney(quotePrice, quotePrice < .01 ? 6 : 2) : '–' }}</strong>
              <span v-if="quoteChange !== undefined" :class="['quote-change', tone(quoteChange)]">{{ percent(quoteChange, 2, true) }}</span>
            </div>
            <p v-if="latestMarketQuote">{{ longDate(latestMarketQuote.date) }}<template v-if="quoteTime"> · {{ quoteTime }} Uhr</template> · {{ latestMarketQuote.source === 'MANUAL' ? 'Manuell' : latestMarketQuote.source }}</p>
            <p v-else>{{ asset.priceDate ? longDate(asset.priceDate) : 'Kein Kurs im Export vorhanden' }}</p>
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
          <span v-if="!comparisonVisible && quotes.length > 1" class="quote-period-change" :class="tone(chartChange)">{{ percent(chartChange, 2, true) }} <span>im Zeitraum</span></span>
        </div>

        <div v-if="quotes.length > 1 && comparisonOptions.length" class="comparison-tools">
          <USelectMenu
            v-model="comparisonId" :items="comparisonOptions" value-key="value"
            :search-input="{ placeholder: 'Name, Ticker oder ISIN' }"
            placeholder="Wertpapier vergleichen" aria-label="Vergleichswertpapier wählen"
            icon="i-lucide-git-compare-arrows" class="comparison-select"
          >
            <template #empty>Kein Wertpapier gefunden.</template>
          </USelectMenu>
          <UButton v-if="comparisonId" variant="ghost" color="neutral" size="sm" icon="i-lucide-x" @click="comparisonId = undefined">
            Vergleich entfernen
          </UButton>
        </div>
        <template v-if="comparisonAsset">
          <p v-if="comparisonStatus === 'loading'" class="comparison-note" role="status">Vergleichskurse werden geladen …</p>
          <p v-else-if="comparisonStatus === 'error'" class="comparison-note" role="status">Die Vergleichskurse konnten nicht geladen werden.</p>
          <p v-else-if="comparisonStatus === 'ready' && !comparisonVisible" class="comparison-note" role="status">
            {{ comparisonQuotes ? 'Für den gewählten Zeitraum liegen weniger als zwei gemeinsame Kurstage vor.' : 'Für dieses Vergleichswertpapier sind keine historischen Kurse hinterlegt.' }}
          </p>
          <div v-else-if="comparisonVisible && comparisonStart && comparisonEnd" class="comparison-summary" aria-live="polite">
            <div class="comparison-legend">
              <span><i class="comparison-swatch" aria-hidden="true" />{{ asset.name }} <small v-if="comparisonCurrency !== quoteCurrency">{{ quoteCurrency }}</small> <strong :class="tone(comparisonEnd.primaryReturnPct)">{{ percent(comparisonEnd.primaryReturnPct, 2, true) }}</strong></span>
              <span><i class="comparison-swatch comparison-swatch-alternate" aria-hidden="true" />{{ comparisonAsset.name }} <small v-if="comparisonCurrency !== quoteCurrency">{{ comparisonCurrency }}</small> <strong :class="tone(comparisonEnd.comparisonReturnPct)">{{ percent(comparisonEnd.comparisonReturnPct, 2, true) }}</strong></span>
            </div>
            <p class="comparison-note">
              {{ longDate(comparisonStart.date) }} bis {{ longDate(comparisonEnd.date) }} · Kursentwicklung ab 0 % ohne Ausschüttungen
              <template v-if="comparisonCurrency !== quoteCurrency"> · ohne Währungsumrechnung</template>
            </p>
          </div>
        </template>

        <EChart
          v-if="quotes.length" :key="comparisonVisible ? 'comparison' : 'price'" :option="chartOptions" :height="374"
          :label="comparisonVisible ? `Kursentwicklung von ${asset.name} und ${comparisonAsset?.name} in Prozent` : holdingsVisible ? `Kursverlauf und Bestand von ${asset.name} mit separater Stückzahlachse` : `Kursverlauf von ${asset.name}`"
          :category-count="chartDates.length" :selected-range="selectedRange"
          :style="{ '--range-top': `${priceGrid.top}px`, '--range-bottom': `${priceGrid.bottom}px` }"
          @select-range="selectRange" @preview-range="setDragRange"
        />
        <p v-else-if="marketStatus === 'loading'" class="empty-state" role="status">Kursdaten werden geladen …</p>
        <p v-else-if="marketStatus === 'error'" class="empty-state" role="status">Die Kursdaten konnten nicht geladen werden.</p>
        <p v-else-if="!allQuotes.length" class="empty-state">Für dieses Wertpapier sind keine historischen Kurse hinterlegt.</p>
        <p v-else class="empty-state">Für diesen Zeitraum liegen keine Kursdaten vor.</p>

        <section v-if="chartDates.length > 1" class="range-measure" aria-labelledby="range-measure-title">
          <div class="range-heading">
            <h2 id="range-measure-title"><UIcon name="i-lucide-ruler" /> Zeitraum messen</h2>
            <UButton
              v-if="startDate || endDate" size="xs" color="neutral" variant="ghost" icon="i-lucide-x"
              @click="clearSelection"
            >Auswahl löschen</UButton>
          </div>
          <div v-if="measuredComparison && comparisonAsset" class="range-results">
            <span>{{ asset.name }} <strong :class="tone(measuredComparison.primaryReturnPct)">{{ percent(measuredComparison.primaryReturnPct, 2, true) }}</strong></span>
            <span>{{ comparisonAsset.name }} <strong :class="tone(measuredComparison.comparisonReturnPct)">{{ percent(measuredComparison.comparisonReturnPct, 2, true) }}</strong></span>
            <span>{{ formatPercentagePoints(measuredComparison.primaryReturnPct - measuredComparison.comparisonReturnPct) }} <small>Differenz für {{ asset.name }}</small></span>
            <small class="measured-dates">{{ longDate(measuredComparison.first.date) }} bis {{ longDate(measuredComparison.last.date) }}</small>
          </div>
          <div v-else-if="measuredRange" class="range-results">
            <span class="range-change" :class="tone(measuredRange.difference)">
              {{ percent(measuredRange.change, 2, true) }} <small>relative Kursänderung</small>
            </span>
            <span :class="tone(measuredRange.difference)">
              {{ measuredRange.difference > 0 ? '+' : '' }}{{ quoteMoney(measuredRange.difference) }} <small>je Anteil</small>
            </span>
            <span class="range-closes">
              {{ quoteMoney(measuredRange.first.close) }} <UIcon name="i-lucide-arrow-right" /> {{ quoteMoney(measuredRange.last.close) }}
              <small>Schlusskurse</small>
            </span>
            <small class="measured-dates">{{ longDate(measuredRange.first.date) }} bis {{ longDate(measuredRange.last.date) }}</small>
          </div>
          <p v-else class="range-hint">Ziehe im Chart von einem Tag zum anderen oder wähle beide Daten aus.</p>
          <p role="status" class="sr-only">
            <template v-if="!dragRange && measuredComparison && comparisonAsset">
              {{ asset.name }} {{ percent(measuredComparison.primaryReturnPct, 2, true) }}, {{ comparisonAsset.name }} {{ percent(measuredComparison.comparisonReturnPct, 2, true) }}, von {{ longDate(measuredComparison.first.date) }} bis {{ longDate(measuredComparison.last.date) }}.
            </template>
            <template v-else-if="!dragRange && measuredRange">Kursänderung {{ percent(measuredRange.change, 2, true) }} von {{ longDate(measuredRange.first.date) }} bis {{ longDate(measuredRange.last.date) }}.</template>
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
            <small v-if="startDate && endDate && !measuredRange && !measuredComparison">Für diese Daten sind im angezeigten Zeitraum keine Kurse verfügbar.</small>
          </div>
        </section>
      </section>

      <div class="detail-side">
        <section class="surface info-card">
          <h2>Wertpapierdaten</h2>
          <dl class="fact-list">
            <div v-if="asset.sector !== '–'"><dt>Branche</dt><dd>{{ asset.sector }}</dd></div>
            <div v-if="asset.country !== '–'"><dt>Land / Region</dt><dd>{{ asset.country }}</dd></div>
            <div><dt>Instrumentwährung</dt><dd>{{ asset.currency }}</dd></div>
          </dl>
          <div v-if="annualQuotes.length" class="annual-range">
            <p>52-Wochen-Spanne</p>
            <div class="range-gauge" role="img" :aria-label="`Spanne von ${quoteMoney(annualLow)} bis ${quoteMoney(annualHigh)}`">
              <span :style="{ left: `${rangePosition}%` }" />
            </div>
            <div class="annual-labels"><span>{{ quoteMoney(annualLow) }}</span><span>{{ quoteMoney(annualHigh) }}</span></div>
          </div>
        </section>

        <section class="surface info-card">
          <h2>Deine Position</h2>
          <template v-if="position">
            <dl class="fact-list">
              <div><dt>{{ position.basisComplete === false ? 'Bekannter Mindestbestand' : 'Stückzahl' }}</dt><dd>{{ numberFormat(position.quantity, 8) }}</dd></div>
              <div><dt>Ø Buy-in</dt><dd>{{ money(position.averageCost, position.averageCost !== null && position.averageCost < .01 ? 8 : 2) }}</dd></div>
              <div><dt>{{ position.asset.valuationKind === 'MARKET' ? 'Marktwert' : 'Wert zum Buchungskurs' }}</dt><dd>{{ money(position.value) }}</dd></div>
              <div>
                <dt>Unrealisiertes Ergebnis</dt>
                <dd :class="tone(position.profit)">
                  {{ money(position.profit) }}
                  <small v-if="position.returnPct !== null" class="position-return">{{ percent(position.returnPct, 2, true) }}</small>
                </dd>
              </div>
              <div v-if="position.asset.valuationKind"><dt>Bewertung</dt><dd>{{ position.asset.valuationKind === 'MARKET' ? position.asset.valuationSource : 'Buchung' }} · {{ position.asset.priceDate ? longDate(position.asset.priceDate) : '–' }}</dd></div>
              <div><dt>Gewichtung</dt><dd>{{ percent(position.weight) }}</dd></div>
            </dl>
            <UButton size="sm" color="neutral" variant="outline" to="/portfolio">Portfolio ansehen</UButton>
          </template>
          <p v-else class="info-empty">Dieses Wertpapier ist aktuell nicht im Portfolio.</p>
        </section>
      </div>
    </div>

    <ResearchAssetInsights :asset="asset" :period="period" :quotes="allQuotes" :market-source="marketSource" :quote-currency="quoteCurrency" :api-base="apiBase" />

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
    <UButton color="neutral" variant="outline" to="/research">Zum Wertpapierkatalog</UButton>
  </div>
</template>

<style scoped>
.asset-page { min-width: 0; }
.catalog-link { display: inline-flex; align-items: center; gap: 5px; margin-bottom: 12px; color: var(--muted); font-size: .85rem; font-weight: 630; }
.catalog-link:hover { color: var(--primary); }
.detail-title { display: flex; align-items: center; gap: 13px; }
.detail-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.detail-mark { display: grid; place-items: center; flex: 0 0 50px; width: 50px; height: 50px; border-radius: 12px; background: color-mix(in srgb, var(--asset-color), white 87%); color: color-mix(in srgb, var(--asset-color), #1b2038 28%); font-size: .91rem; font-weight: 750; }
.asset-details-grid { display: grid; grid-template-columns: minmax(0, 2.2fr) minmax(242px, 1fr); align-items: start; gap: 18px; }
.quote-card { min-width: 0; padding: 18px 17px 10px; }
.quote-header { display: flex; flex-wrap: wrap; align-items: start; justify-content: space-between; gap: 12px; margin-bottom: 14px; }
.quote-eyeline { color: var(--muted); font-size: .83rem; font-weight: 650; }
.quote-value { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 12px; margin: 4px 0; }
.quote-value strong { color: var(--ink); font-size: clamp(1.6rem, 3.2vw, 2.4rem); line-height: 1.15; font-variant-numeric: tabular-nums; letter-spacing: -.055em; }
.quote-change, .quote-period-change { font-size: .8rem; font-weight: 700; font-variant-numeric: tabular-nums; }
.quote-period-change { margin-left: auto; }
.quote-period-change > span, .quote-header p { color: var(--muted); font-weight: 500; font-size: .79rem; }
.quote-tools { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 14px; padding: 9px 0 5px; border-top: 1px solid var(--line); }
.quote-checks, .quote-modes { display: inline-flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.quote-modes { gap: 2px; padding: 2px; border: 1px solid var(--line); border-radius: 8px; background: #f7f8fb; }
.quote-modes button { display: inline-flex; align-items: center; gap: 5px; padding: 4px 7px; color: var(--muted); font-size: .78rem; font-weight: 650; border-radius: 6px; }
.quote-modes button[aria-pressed="true"] { color: var(--primary); background: white; box-shadow: 0 1px 3px #15213a18; }
.comparison-tools { display: flex; flex-wrap: wrap; align-items: center; gap: 5px 8px; padding: 6px 0; }
.comparison-select { width: min(100%, 340px); }
.comparison-summary { display: grid; gap: 4px; padding: 5px 0; }
.comparison-legend { display: flex; flex-wrap: wrap; column-gap: 16px; row-gap: 6px; color: var(--ink); font-size: .82rem; }
.comparison-legend span { display: inline-flex; flex-wrap: wrap; align-items: baseline; gap: 6px; }
.comparison-legend small { color: var(--muted); font-size: .75rem; }
.comparison-legend strong { font-variant-numeric: tabular-nums; }
.comparison-swatch { display: inline-block; flex: 0 0 14px; align-self: center; border-top: 2px solid #6548ec; }
.comparison-swatch-alternate { border-color: #3469ad; border-top-style: dashed; }
.comparison-note { color: var(--muted); font-size: .79rem; }
.range-measure { margin: 6px 0; padding: 12px 13px; border: 1px solid #eae5fb; border-radius: 9px; background: #f9f8ff; }
.range-heading { display: flex; align-items: center; justify-content: space-between; gap: .5rem; min-height: 26px; }
.range-heading h2 { display: flex; align-items: center; gap: .43rem; color: var(--ink); font-size: .88rem; font-weight: 680; }
.range-heading h2 .iconify { color: var(--primary); }
.range-hint { margin: 4px 0 9px; color: var(--muted); font-size: .84rem; }
.range-results { display: flex; flex-wrap: wrap; align-items: baseline; gap: .25rem 1rem; margin: 3px 0 8px; color: var(--ink); font-size: .9rem; font-weight: 650; font-variant-numeric: tabular-nums; }
.range-results small { color: var(--muted); font-size: .77rem; font-weight: 500; }
.range-results .measured-dates { flex-basis: 100%; }
.range-change { font-size: 1rem; }
.range-closes .iconify { vertical-align: middle; color: var(--muted); }
.range-fields { display: flex; flex-wrap: wrap; gap: .55rem .85rem; align-items: center; }
.range-fields label { display: inline-flex; flex-wrap: wrap; align-items: center; gap: .35rem; color: var(--muted); font-size: .78rem; font-weight: 600; }
.range-fields input { min-width: 0; padding: 3px 6px; border: 1px solid var(--line); border-radius: 5px; background: #fff; color: var(--ink); font-size: .8rem; font-weight: 500; }
.range-fields > small { color: var(--muted); font-size: .78rem; }
.detail-side { display: grid; gap: 16px; }
.info-card { padding: 17px; }
.info-card h2 { font-size: 1.03rem; font-weight: 720; letter-spacing: -.022em; }
.fact-list { display: grid; margin: 9px 0; }
.fact-list > div { display: grid; grid-template-columns: 1fr auto; align-items: baseline; gap: 9px; padding: 9px 0; font-size: .84rem; }
.fact-list > div + div { border-top: 1px solid var(--line); }
.fact-list dt { color: var(--muted); }
.fact-list dd { text-align: right; font-weight: 680; font-variant-numeric: tabular-nums; }
.position-return { display: block; font-size: .75rem; }
.annual-range { display: grid; gap: 8px; margin-top: 12px; font-size: .82rem; }
.annual-range p { font-weight: 680; }
.range-gauge { height: 6px; border-radius: 10px; background: linear-gradient(90deg, #f8d5db, #eee8ff, #bde8d9); position: relative; }
.range-gauge span { position: absolute; width: 11px; height: 11px; top: 50%; border-radius: 50%; transform: translate(-50%, -50%); border: 2px solid white; background: var(--primary); box-shadow: 0 0 0 1px #6853df44; }
.annual-labels { display: flex; justify-content: space-between; color: var(--muted); font-variant-numeric: tabular-nums; }
.info-empty, .about-asset p { margin-top: 8px; color: var(--muted); font-size: .9rem; }
.about-asset { margin-top: 18px; }
.research-missing { padding-block: 44px; }
@media (max-width: 970px) {
  .asset-details-grid { grid-template-columns: 1fr; }
  .detail-side { grid-template-columns: 1fr 1fr; }
}
@media (max-width: 590px) {
  .quote-card { padding-inline: 12px; }
  .detail-side { grid-template-columns: 1fr; }
  .quote-period-change { margin-left: 0; }
}
</style>
