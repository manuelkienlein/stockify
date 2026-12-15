<script setup lang="ts">
import type { EChartsOption } from 'echarts'
import { buildQuantityTimeline } from '~/features/research/utils/asset-holdings'
import { longDate } from '~/shared/utils/format'
import type { Asset, PricePoint, Transaction } from '~/shared/domain/portfolio-data'
import { periodStartDate, researchColors as colors } from '~/features/research/utils/research'
import type { Period } from '~/features/research/utils/research'

const { money } = usePortfolioCurrency()

const props = defineProps<{
  asset: Asset
  trades: Transaction[]
  quotes: PricePoint[]
  period: Period
  ledgerDate: string
  marketSource?: string
  quoteCurrency: string
}>()
const canShowPrice = computed(() => props.quotes.length > 0)
const comparePrice = ref(false)
const range = ref<Period>(canShowPrice.value ? props.period : 'ALL')
const quantityFormat = new Intl.NumberFormat('de-DE', { maximumFractionDigits: 10 })
const volumeColor = '#178879'
const timestamp = (date: string) => Date.parse(`${date}T00:00:00Z`)

watch(
  () => props.period,
  (period) => {
    if (canShowPrice.value) range.value = period
  },
)

const from = computed(() => periodStartDate(props.ledgerDate, range.value))
const pricedPoints = computed(() => props.quotes.filter((point) => !from.value || point.date >= from.value))
const showPrice = computed(() => comparePrice.value && pricedPoints.value.length > 0)
const points = computed(() => buildQuantityTimeline(props.trades, props.ledgerDate, from.value))
const end = computed(() => points.value.at(-1))
const change = computed(() => {
  const start = points.value[0]
  return start && end.value ? end.value.quantity - (start.quantity - start.change) : undefined
})
const shortPosition = computed(() => points.value.some((point) => point.quantity < 0))

const options = computed<EChartsOption>(() => {
  const price = showPrice.value
  const singleDate = !price && points.value.length === 1 && end.value ? timestamp(end.value.date) : undefined
  return {
    useUTC: true,
    animationDuration: 220,
    grid: { top: price ? 23 : 15, left: 61, right: price ? 58 : 20, bottom: price ? 56 : 33 },
    tooltip: { trigger: 'axis', confine: true },
    legend: { show: price, bottom: 1, textStyle: { color: colors.label } },
    xAxis: {
      type: 'time',
      axisLine: { lineStyle: { color: colors.grid } },
      axisTick: { show: false },
      axisLabel: { color: colors.label, hideOverlap: true, fontSize: 11 },
      ...(singleDate === undefined ? {} : { min: singleDate - 86_400_000, max: singleDate + 86_400_000 }),
    },
    yAxis: [
      {
        type: 'value',
        name: price ? 'Stück' : '',
        splitNumber: 4,
        nameTextStyle: { color: volumeColor },
        axisLabel: { color: colors.label, formatter: (value) => quantityFormat.format(value) },
        splitLine: { lineStyle: { color: colors.grid, type: 'dashed' } },
      },
      ...(price
        ? [
            {
              type: 'value' as const,
              name: 'Kurs',
              scale: true,
              splitNumber: 4,
              nameTextStyle: { color: colors.portfolio },
              axisLabel: { color: colors.label, formatter: (value: number) => money(value, 0, props.quoteCurrency) },
              splitLine: { show: false },
            },
          ]
        : []),
    ],
    series: [
      {
        type: 'line',
        name: 'Bestand',
        step: 'end',
        showSymbol: !price,
        symbolSize: 6,
        data: points.value.map((point) => [timestamp(point.date), point.quantity]),
        lineStyle: { color: volumeColor, width: 2.4 },
        itemStyle: { color: volumeColor },
        areaStyle: price ? undefined : { color: '#17887925' },
        tooltip: {
          valueFormatter: (value) => (typeof value === 'number' ? `${quantityFormat.format(value)} Stück` : '–'),
        },
      },
      ...(price
        ? [
            {
              type: 'line' as const,
              name: 'Schlusskurs',
              yAxisIndex: 1,
              showSymbol: false,
              data: pricedPoints.value.map((point) => [timestamp(point.date), point.close]),
              lineStyle: { color: colors.portfolio, width: 2 },
              itemStyle: { color: colors.portfolio },
              tooltip: {
                valueFormatter: (value: unknown) =>
                  typeof value === 'number' ? money(value, 2, props.quoteCurrency) : '–',
              },
            },
          ]
        : []),
    ],
  }
})

function displayChange(value: number) {
  return `${value > 0 ? '+' : ''}${quantityFormat.format(value)}`
}
</script>

<template>
  <section class="surface holding-card" :aria-label="`Bestandsverlauf von ${asset.name}`">
    <header class="surface-heading holding-heading">
      <div>
        <h2>{{ showPrice ? 'Bestand und Kurs' : 'Bestandsverlauf' }}</h2>
        <p v-if="showPrice">
          Stückzahl in heutiger Stückelung und Kurs in {{ quoteCurrency
          }}<template v-if="marketSource"> · {{ marketSource }}</template>
        </p>
        <p v-else>Historische Bestände in heutiger Stückelung</p>
      </div>
    </header>

    <div class="holding-controls">
      <ResearchPeriodPicker v-model="range" />
      <UCheckbox v-if="canShowPrice" v-model="comparePrice" label="Kursvergleich" />
    </div>

    <template v-if="end">
      <dl class="holding-metrics">
        <div>
          <dt>Bestand am {{ longDate(end.date) }}</dt>
          <dd>{{ quantityFormat.format(end.quantity) }} Stück</dd>
        </div>
        <div v-if="change !== undefined">
          <dt>Stückzahländerung im Zeitraum</dt>
          <dd>{{ displayChange(change) }} Stück</dd>
        </div>
      </dl>
      <EChart
        :option="options"
        :height="290"
        :label="showPrice ? 'Schlusskurs und Stückzahl auf zwei Achsen' : 'Stufenverlauf der gehaltenen Stückzahl'"
      />
      <p v-if="shortPosition" class="holding-caption">
        Ein negativer Bestand kann auf fehlende ältere Buchungen hinweisen.
      </p>
      <details v-if="!showPrice && points.length > 1" class="holding-details">
        <summary>Stückzahlen als Tabelle</summary>
        <div class="holding-table-wrap">
          <table class="data-table">
            <thead>
              <tr>
                <th scope="col">Datum</th>
                <th scope="col" class="numeric">Bestand</th>
                <th scope="col" class="numeric">Stückzahländerung</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="point in points" :key="point.date">
                <td>{{ longDate(point.date) }}</td>
                <td class="numeric">{{ quantityFormat.format(point.quantity) }}</td>
                <td class="numeric">{{ point.change ? displayChange(point.change) : '–' }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </details>
    </template>
    <p v-else class="empty-state">
      {{
        showPrice
          ? 'Für den gewählten Zeitraum liegen keine Kurse vor.'
          : 'Für dieses Wertpapier ist in diesem Zeitraum kein Bestand erfasst.'
      }}
    </p>
  </section>
</template>

<style scoped>
.holding-card {
  min-width: 0;
  padding: 18px;
}
.holding-heading p {
  margin-top: 3px;
}
.holding-controls {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 13px;
}
.holding-metrics {
  display: flex;
  align-items: flex-start;
  flex-wrap: wrap;
  gap: 11px 22px;
  margin: 14px 0 7px;
}
.holding-metrics dt,
.holding-caption {
  color: var(--muted);
  font-size: 0.79rem;
}
.holding-metrics dd {
  font-variant-numeric: tabular-nums;
  font-size: 1.04rem;
  font-weight: 680;
}
.holding-details {
  margin-top: 7px;
  color: var(--muted);
  font-size: 0.82rem;
}
.holding-details summary {
  width: fit-content;
  color: var(--primary);
  cursor: pointer;
}
.holding-table-wrap {
  position: relative;
  overflow: auto;
  margin-top: 8px;
}
.holding-table-wrap td {
  white-space: nowrap;
}
@media (max-width: 460px) {
  .holding-card {
    padding: 13px;
  }
}
</style>
