<script setup lang="ts">
import type { EChartsOption } from 'echarts'
import type { AnnualReport } from '~/utils/annual-report'
import { longDate, money, numberFormat, percent } from '~/utils/format'

const props = defineProps<{ report: AnnualReport }>()
const view = ref<'wealth' | 'return'>('wealth')

const colors = {
  portfolio: '#6347eb', benchmark: '#6f83a2', positive: '#16947b',
  negative: '#c7506b', zero: '#8693a8', label: '#667289', line: '#e9edf4',
}
const monthLabels = ['Jan', 'Feb', 'Mär', 'Apr', 'Mai', 'Jun', 'Jul', 'Aug', 'Sep', 'Okt', 'Nov', 'Dez']
const shortMonth = new Intl.DateTimeFormat('de-DE', { month: 'short', timeZone: 'UTC' })
const shortDay = new Intl.DateTimeFormat('de-DE', { day: 'numeric', month: 'short', timeZone: 'UTC' })

function valueInEuro(value: unknown) {
  return typeof value === 'number' && Number.isFinite(value) ? money(value) : '–'
}

function valueInPercent(value: unknown) {
  return typeof value === 'number' && Number.isFinite(value) ? percent(value, 2, true) : '–'
}

function compactEuro(value: number) {
  const magnitude = Math.abs(value)
  if (magnitude >= 1e6) return `${numberFormat(value / 1e6, value % 1e6 ? 1 : 0)} Mio. €`
  if (magnitude >= 1e3) return `${numberFormat(value / 1e3, value % 1e3 ? 1 : 0)} Tsd. €`
  return money(value, 0)
}

function formatMonth(value: number) {
  const spansMonths = Date.parse(props.report.endDate) - Date.parse(props.report.startDate) >= 70 * 86_400_000
  return (spansMonths ? shortMonth : shortDay).format(value).replace(/\.$/, '')
}

function monthName(month: number) {
  return monthLabels[month - 1] ?? ''
}

function baseTimeChart(isEuro: boolean): EChartsOption {
  return {
    animationDuration: 250,
    useUTC: true,
    grid: { top: 16, bottom: 32, left: isEuro ? 86 : 56, right: 12 },
    tooltip: { confine: true, trigger: 'axis', valueFormatter: isEuro ? valueInEuro : valueInPercent },
    xAxis: {
      type: 'time', splitNumber: 6, axisTick: { show: false }, axisLine: { lineStyle: { color: colors.line } },
      axisLabel: { color: colors.label, hideOverlap: true, formatter: formatMonth },
    },
    yAxis: {
      type: 'value', scale: isEuro, splitNumber: 4, axisLabel: { color: colors.label, formatter: isEuro ? compactEuro : '{value} %' },
      splitLine: { lineStyle: { color: colors.line, type: 'dashed' } },
    },
  }
}

const chartTitle = computed(() => view.value === 'wealth' ? 'Vermögensverlauf' : 'Renditeverlauf')
const chartSubtitle = computed(() => view.value === 'wealth'
  ? 'Depotwert im Vergleich zu Startwert plus Nettoeinzahlungen.'
  : 'Zeitgewichtete Rendite und Benchmark seit Beginn des Berichtzeitraums.')
const chartAvailable = computed(() => view.value === 'wealth'
  ? props.report.series.length > 0
  : props.report.series.some(point => point.returnPct != null || point.benchmarkPct != null))
const hasBenchmark = computed(() => props.report.series.some(point => point.benchmarkPct != null))

const trajectory = computed<EChartsOption>(() => {
  const isEuro = view.value === 'wealth'
  const points = props.report.series
  const primaryName = isEuro ? 'Depotwert' : 'Portfolio'
  const comparisonName = isEuro ? 'Startwert + Nettozahlungen' : 'Benchmark (Demo)'

  return {
    ...baseTimeChart(isEuro),
    color: [colors.portfolio, colors.benchmark],
    series: [
      {
        type: 'line', name: primaryName, showSymbol: points.length === 1,
        data: points.map(point => [point.date, isEuro ? point.value : point.returnPct]),
        encode: { x: 0, y: 1, tooltip: 1 },
        lineStyle: { width: 2.7 }, z: 2,
        areaStyle: { color: { type: 'linear', x: 0, y: 0, x2: 0, y2: 1, colorStops: [
          { offset: 0, color: '#765cf331' }, { offset: 1, color: '#765cf304' },
        ] } },
      },
      ...(isEuro || hasBenchmark.value ? [{
        type: 'line' as const, name: comparisonName, showSymbol: points.length === 1,
        data: points.map(point => [point.date, isEuro ? props.report.openingValue + point.netFlows : point.benchmarkPct]),
        encode: { x: 0, y: 1, tooltip: 1 },
        step: isEuro ? 'end' as const : false as const,
        lineStyle: { width: 1.8, type: 'dashed' as const, color: colors.benchmark },
      }] : []),
    ],
  }
})

const availableMonths = computed(() => props.report.months.filter(month => month.returnPct != null))
const hasPartialMonth = computed(() => availableMonths.value.some(month => month.partial))
const monthly = computed<EChartsOption>(() => ({
  animationDuration: 260,
  grid: { top: 14, bottom: 30, left: 52, right: 11 },
  tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' }, confine: true, valueFormatter: valueInPercent },
  xAxis: {
    type: 'category', data: props.report.months.map(month => `${monthName(month.month)}${month.partial && month.returnPct != null ? '*' : ''}`),
    axisLine: { lineStyle: { color: colors.line } }, axisTick: { show: false }, axisLabel: { color: colors.label, hideOverlap: true, fontSize: 11 },
  },
  yAxis: {
    type: 'value', splitNumber: 4, axisLabel: { color: colors.label, formatter: '{value} %' },
    splitLine: { lineStyle: { color: colors.line, type: 'dashed' } },
  },
  series: [{
    type: 'bar', name: 'Monatsrendite', barMaxWidth: 29,
    data: props.report.months.map(month => month.returnPct == null ? null : ({
      value: month.returnPct,
      itemStyle: {
        color: month.returnPct > 0 ? colors.positive : month.returnPct < 0 ? colors.negative : colors.zero,
        opacity: month.partial ? 0.56 : 1,
        borderRadius: month.returnPct >= 0 ? [4, 4, 0, 0] : [0, 0, 4, 4],
      },
    })),
  }],
}))

const drawdown = computed<EChartsOption>(() => ({
  ...baseTimeChart(false),
  yAxis: {
    type: 'value', max: 0, min: props.report.maxDrawdownPct === 0 ? -1 : undefined,
    splitNumber: 4, axisLabel: { color: colors.label, formatter: '{value} %' },
    splitLine: { lineStyle: { color: colors.line, type: 'dashed' } },
  },
  color: [colors.negative],
  series: [{
    type: 'line', name: 'Drawdown', showSymbol: props.report.series.length === 1,
    data: props.report.series.map(point => [point.date, point.drawdownPct]),
    encode: { x: 0, y: 1, tooltip: 1 },
    lineStyle: { width: 2.2 }, areaStyle: { color: '#c7506b29', origin: 0 },
    ...(props.report.drawdownLowDate && props.report.maxDrawdownPct != null && props.report.maxDrawdownPct < 0 ? {
      markPoint: {
        symbol: 'circle', symbolSize: 8, label: { show: false }, itemStyle: { color: colors.negative },
        data: [{ name: 'Tiefpunkt', coord: [props.report.drawdownLowDate, props.report.maxDrawdownPct], value: props.report.maxDrawdownPct }],
      },
    } : {}),
  }],
}))
</script>

<template>
  <div class="annual-report-charts">
    <section class="surface report-chart trajectory-card" aria-labelledby="annual-trajectory-title">
      <header class="surface-heading chart-heading">
        <div>
          <h2 id="annual-trajectory-title">{{ chartTitle }}</h2>
          <p>{{ chartSubtitle }}</p>
        </div>
        <div class="choice-bar chart-selector" role="group" aria-label="Ansicht für Jahresverlauf">
          <button type="button" :aria-pressed="view === 'wealth'" @click="view = 'wealth'">Vermögen (€)</button>
          <button type="button" :aria-pressed="view === 'return'" @click="view = 'return'">Rendite (%)</button>
        </div>
      </header>
      <template v-if="chartAvailable">
        <div class="chart-legend" aria-label="Legende">
          <span><i class="legend-line" aria-hidden="true" />{{ view === 'wealth' ? 'Depotwert' : 'Portfolio' }}</span>
          <span v-if="view === 'wealth' || hasBenchmark"><i class="legend-line legend-comparison" aria-hidden="true" />{{ view === 'wealth' ? 'Startwert + Nettozahlungen' : 'Benchmark (Demo)' }}</span>
        </div>
        <EChart :option="trajectory" height="clamp(210px, 30vw, 305px)" :label="`${chartTitle} ${report.year}`" />
      </template>
      <p v-else class="empty-state">Für diesen Zeitraum liegen keine Werte vor.</p>
    </section>

    <div class="report-charts-pair">
      <section class="surface report-chart" aria-labelledby="annual-monthly-title">
        <header class="surface-heading chart-heading">
          <div>
            <h2 id="annual-monthly-title">Monatsrenditen</h2>
            <p>Zeitgewichtete Rendite je Kalendermonat.</p>
          </div>
        </header>
        <template v-if="availableMonths.length">
          <EChart :option="monthly" :height="212" :label="`Positive und negative Monatsrenditen ${report.year}`" />
          <div class="chart-notes">
            <span v-if="hasPartialMonth">* Monat nur teilweise abgedeckt</span>
            <details class="monthly-values">
              <summary>Monatswerte anzeigen</summary>
              <table class="data-table monthly-table">
                <thead><tr><th scope="col">Monat</th><th scope="col" class="numeric">Rendite</th><th scope="col" class="numeric">Benchmark</th></tr></thead>
                <tbody>
                  <tr v-for="month in availableMonths" :key="month.month">
                    <td>{{ monthName(month.month) }}{{ month.partial ? ' *' : '' }}</td>
                    <td class="numeric">{{ valueInPercent(month.returnPct) }}</td>
                    <td class="numeric">{{ valueInPercent(month.benchmarkPct) }}</td>
                  </tr>
                </tbody>
              </table>
            </details>
          </div>
        </template>
        <p v-else class="empty-state">Für dieses Jahr lässt sich noch keine Monatsrendite berechnen.</p>
      </section>

      <section class="surface report-chart" aria-labelledby="annual-drawdown-title">
        <header class="surface-heading chart-heading">
          <div>
            <h2 id="annual-drawdown-title">Drawdown</h2>
            <p>Rückgang vom bisherigen Renditehoch im Berichtsjahr.</p>
          </div>
        </header>
        <EChart v-if="report.maxDrawdownPct != null" :option="drawdown" :height="212" :label="`Drawdown-Verlauf ${report.year}`" />
        <p v-else class="empty-state">Für dieses Jahr lässt sich noch kein Drawdown berechnen.</p>
        <p v-if="report.drawdownLowDate && report.maxDrawdownPct != null && report.maxDrawdownPct < 0" class="chart-notes drawdown-note">
          Tiefpunkt am {{ longDate(report.drawdownLowDate) }}
        </p>
      </section>
    </div>
  </div>
</template>

<style scoped>
.annual-report-charts { container-type: inline-size; display: grid; gap: 16px; }
.report-chart { padding: 18px 17px 13px; }
.chart-heading { margin: 0 3px 4px; }
.chart-selector { flex: none; }
.chart-legend { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 17px; margin: 13px 3px 0; color: var(--muted); font-size: .79rem; }
.chart-legend span { display: flex; align-items: center; gap: 6px; }
.legend-line { display: block; width: 15px; border-top: 2px solid #6347eb; border-radius: 2px; }
.legend-comparison { border-color: #6f83a2; border-top-style: dashed; }
.report-charts-pair { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
.chart-notes { display: flex; flex-direction: column; align-items: flex-start; gap: 5px; padding: 2px 3px 4px; color: var(--muted); font-size: .76rem; }
.monthly-values { width: 100%; }
.monthly-values summary { width: fit-content; cursor: pointer; color: var(--primary); font-weight: 570; }
.monthly-table { margin-top: 8px; }
.monthly-table :is(th, td) { padding: 6px 9px; }
.drawdown-note { margin: 0; }
@container (max-width: 700px) { .report-charts-pair { grid-template-columns: minmax(0, 1fr); } }
@media (max-width: 510px) { .chart-heading { flex-wrap: wrap; } .report-chart { padding-inline: 12px; } }
@media print { .chart-selector { display: none; } .report-chart { break-inside: avoid; } }
</style>
