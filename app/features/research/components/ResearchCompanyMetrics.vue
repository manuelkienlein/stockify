<script setup lang="ts">
import type { EChartsOption } from 'echarts'
import { companyMetrics, financialValue, type CompanyMetric } from '~/features/research/utils/company-metrics'
import { longDate, numberFormat } from '~/shared/utils/format'
import type { FinancialPeriod, FinancialSeries } from '~/features/research/api/research-backend'

const props = defineProps<{ series?: FinancialSeries }>()
const reports = computed(() => props.series?.periods ?? [])
const hasAnnual = computed(() => reports.value.some((row) => row.fiscalPeriod === 'FY'))
const hasQuarters = computed(() => reports.value.some((row) => row.fiscalPeriod !== 'FY'))
const annual = ref(hasAnnual.value)
const periods = computed(() => reports.value.filter((row) => (row.fiscalPeriod === 'FY') === annual.value))
const byPeriod = computed(() => new Map(periods.value.map((row) => [periodLabel(row), row])))
const rows = computed(() =>
  companyMetrics.map((metric) => ({
    ...metric,
    values: periods.value.map((row) =>
      financialValue(metric.key, row, byPeriod.value.get(periodLabel(row, row.fiscalYear - 1))),
    ),
  })),
)
const metricKey = ref<CompanyMetric['key']>(
  rows.value.find((metric) => metric.values.some((value) => value != null))?.key ?? 'revenue',
)
const selected = computed(() => rows.value.find((metric) => metric.key === metricKey.value)!)
const hasValues = computed(() => selected.value.values.some((value) => value != null))
const emptyMessage = computed(() => {
  if (!periods.value.length) return 'Für diese Aktie sind noch keine Unternehmensberichte hinterlegt.'
  if (metricKey.value === 'priceBook')
    return 'Das KBV fehlt im Bericht. Die Berechnung benötigt einen positiven Buchwert je Aktie und einen Schlusskurs in Berichtswährung zum Periodenende.'
  if (metricKey.value === 'dividendYield')
    return annual.value
      ? 'Die Dividendenrendite fehlt im Bericht. Die Berechnung benötigt die Jahresdividende je Aktie und einen Schlusskurs in Berichtswährung zum Jahresende.'
      : 'Die Dividendenrendite wird für abgeschlossene Geschäftsjahre berechnet.'
  return 'Für diese Kennzahl liegen im gewählten Zeitraum keine Werte vor.'
})
const compact = new Intl.NumberFormat('de-DE', {
  notation: 'compact',
  compactDisplay: 'short',
  maximumFractionDigits: 2,
})
function unit(metric: CompanyMetric) {
  return metric.unit === 'amount' || metric.unit === 'perShare' ? (props.series?.currency ?? '') : metric.unit
}
function format(value: number | null, metric: CompanyMetric) {
  if (value == null) return '–'
  return metric.unit === 'amount' ? compact.format(value) : numberFormat(value, 2)
}
function periodLabel(row: FinancialPeriod, year = row.fiscalYear) {
  return row.fiscalPeriod === 'FY' ? String(year) : row.fiscalPeriod + ' ' + year
}
const chart = computed<EChartsOption>(() => {
  const metric = selected.value
  return {
    animation: false,
    grid: { top: 12, right: 12, bottom: 30, left: 64 },
    tooltip: {
      trigger: 'axis',
      valueFormatter: (v) => (v == null ? '–' : format(Number(v), metric) + ' ' + unit(metric)),
    },
    xAxis: {
      type: 'category',
      data: periods.value.map((row) => periodLabel(row)).reverse(),
      axisTick: { show: false },
    },
    yAxis: {
      type: 'value',
      axisLabel: { formatter: (v: number) => compact.format(v) },
      splitLine: { lineStyle: { color: '#88888830' } },
    },
    series: [
      {
        type: 'bar',
        name: metric.label,
        data: metric.values.slice().reverse(),
        barMaxWidth: 42,
        itemStyle: { color: '#7563cc' },
      },
    ],
  }
})
</script>
<template>
  <div class="metrics">
    <div class="controls">
      <label v-if="hasQuarters && hasAnnual"
        >Zeitraum
        <select v-model="annual">
          <option :value="true">Geschäftsjahre</option>
          <option :value="false">Quartale</option>
        </select>
      </label>
      <label
        >Kennzahl im Diagramm
        <select v-model="metricKey">
          <option v-for="metric in rows" :key="metric.key" :value="metric.key">{{ metric.label }}</option>
        </select>
      </label>
    </div>
    <figure>
      <figcaption>
        {{ selected.label }} <small>{{ unit(selected) }}</small>
      </figcaption>
      <EChart v-if="hasValues" :option="chart" :height="194" :label="selected.label + ' im Zeitverlauf'" />
      <p v-else class="empty-state" role="status">{{ emptyMessage }}</p>
    </figure>
    <div class="comparison" tabindex="0" role="region" aria-label="Kennzahlenvergleich">
      <table class="data-table">
        <thead>
          <tr>
            <th scope="col">Kennzahl</th>
            <th v-if="!periods.length" scope="col" class="numeric">Wert</th>
            <th v-for="row in periods" :key="periodLabel(row)" class="numeric" scope="col">{{ periodLabel(row) }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="metric in rows" :key="metric.key">
            <th scope="row">
              {{ metric.label }} <small>{{ unit(metric) }}</small>
            </th>
            <td v-if="!periods.length" class="numeric">–</td>
            <td v-for="(value, i) in metric.values" :key="i" class="numeric">{{ format(value, metric) }}</td>
          </tr>
          <tr v-if="periods.length">
            <th scope="row">Periodenende</th>
            <td v-for="row in periods" :key="periodLabel(row)" class="numeric">{{ longDate(row.periodEnd) }}</td>
          </tr>
          <tr v-if="periods.some((row) => row.publishedOn)">
            <th scope="row">Veröffentlicht am</th>
            <td v-for="row in periods" :key="periodLabel(row)" class="numeric">
              {{ row.publishedOn ? longDate(row.publishedOn) : '–' }}
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <p v-if="hasValues && ['priceBook', 'dividendYield', 'pe'].includes(metricKey)" class="caption">
      Für die Berechnung verwendet Stockify einen Schlusskurs in Berichtswährung am Periodenende oder bis zu sieben Tage
      davor. Im Unternehmensbericht hinterlegte Werte haben Vorrang.
    </p>
  </div>
</template>
<style scoped>
.controls {
  display: flex;
  flex-wrap: wrap;
  gap: 0.75rem;
}
.controls label,
.caption,
small {
  color: var(--muted);
  font-size: 0.8rem;
}
.controls select {
  display: block;
  margin-top: 0.2rem;
  padding: 0.35rem 0.55rem;
  border: 1px solid var(--line);
  border-radius: 0.4rem;
  color: var(--ink);
}
figure {
  margin: 1rem 0;
}
figcaption {
  font-size: 1.05rem;
  font-weight: 650;
}
small {
  font-weight: 450;
}
.comparison {
  overflow-x: auto;
}
.comparison th:first-child {
  position: sticky;
  left: 0;
  background: var(--surface, white);
  text-align: left;
}
.comparison td {
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.caption {
  margin-top: 0.75rem;
}
</style>
