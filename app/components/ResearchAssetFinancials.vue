<script setup lang="ts">
import type { EChartsOption } from 'echarts'
import type { FiscalYear } from '~/utils/asset-fundamentals'
import { getFinancialYears } from '~/utils/asset-fundamentals'
import type { Asset } from '~/utils/portfolio-data'
import { money, numberFormat, percent } from '~/utils/format'
import { researchColors as colors } from '~/utils/research'

const props = defineProps<{ asset: Asset }>()
const years = computed(() => getFinancialYears(props.asset.id))
const chartMode = ref('operations')
const viewOptions = [
  { value: 'operations', label: 'Umsatz & Ergebnis' },
  { value: 'valuation', label: 'Bewertung' },
]

const metrics: { key: Exclude<keyof FiscalYear, 'year'>; label: string; format: (value: number) => string }[] = [
  { key: 'revenue', label: 'Umsatz', format: value => `${numberFormat(value, 1)} Mrd. €` },
  { key: 'operatingIncome', label: 'Operatives Ergebnis (EBIT)', format: value => `${numberFormat(value, 1)} Mrd. €` },
  { key: 'freeCashFlow', label: 'Freier Cashflow', format: value => `${numberFormat(value, 1)} Mrd. €` },
  { key: 'margin', label: 'Operative Marge', format: value => percent(value, 1) },
  { key: 'earningsPerShare', label: 'Gewinn je Aktie', format: value => money(value) },
  { key: 'priceEarnings', label: 'Kurs-Gewinn-Verhältnis', format: value => `${numberFormat(value, 1)} ×` },
]

const chartOptions = computed<EChartsOption>(() => {
  const operations = chartMode.value === 'operations'
  const series: NonNullable<EChartsOption['series']> = operations ? [
    { type: 'bar', name: 'Umsatz', data: years.value.map(row => row.revenue), barMaxWidth: 29, itemStyle: { color: '#765cf3', borderRadius: [4, 4, 0, 0] } },
    { type: 'bar', name: 'EBIT', data: years.value.map(row => row.operatingIncome), barMaxWidth: 29, itemStyle: { color: '#9d8bf7', borderRadius: [4, 4, 0, 0] } },
    { type: 'bar', name: 'Freier Cashflow', data: years.value.map(row => row.freeCashFlow), barMaxWidth: 29, itemStyle: { color: '#27a697', borderRadius: [4, 4, 0, 0] } },
  ] : [
    { type: 'line', name: 'Gewinn je Aktie', data: years.value.map(row => row.earningsPerShare), symbolSize: 8, lineStyle: { width: 2.5 }, itemStyle: { color: '#765cf3' } },
    { type: 'line', name: 'KGV', yAxisIndex: 1, data: years.value.map(row => row.priceEarnings), symbolSize: 8, lineStyle: { width: 2.5 }, itemStyle: { color: '#27a697' } },
  ]

  return {
    animationDuration: 240,
    grid: { top: 20, right: operations ? 16 : 54, left: 62, bottom: 64 },
    legend: { bottom: 3, textStyle: { color: colors.label } },
    tooltip: { trigger: 'axis', confine: true },
    xAxis: {
      type: 'category', data: years.value.map(row => String(row.year)),
      axisLabel: { color: colors.label }, axisLine: { lineStyle: { color: colors.grid } }, axisTick: { show: false },
    },
    yAxis: [
      { type: 'value', axisLabel: { color: colors.label, formatter: value => operations ? `${numberFormat(value, 0)} Mrd.` : money(value, 0) }, splitLine: { lineStyle: { type: 'dashed', color: colors.grid } } },
      ...(!operations ? [{ type: 'value' as const, splitLine: { show: false }, axisLabel: { color: colors.label, formatter: (value: number) => `${numberFormat(value, 0)} ×` } }] : []),
    ],
    series,
  }
})
</script>

<template>
  <section class="surface financial-card">
    <header class="surface-heading financial-heading">
      <div>
        <h2>Fundamentaldaten nach Geschäftsjahr</h2>
        <p>Simulierte Kennzahlen in EUR zur Illustration der Analyse.</p>
      </div>
      <USelect v-if="years.length" v-model="chartMode" :items="viewOptions" aria-label="Kennzahlen im Jahresvergleich" />
    </header>
    <template v-if="years.length">
      <div class="financial-chart"><EChart :option="chartOptions" :height="300" label="Verlauf ausgewählter Kennzahlen nach Geschäftsjahr" /></div>
      <div class="financial-scroll" tabindex="0" role="region" aria-label="Kennzahlentabelle horizontal scrollen">
        <table class="data-table">
          <thead><tr><th>Geschäftsjahr</th><th v-for="entry in years" :key="entry.year" class="numeric" scope="col">{{ entry.year }}</th></tr></thead>
          <tbody>
            <tr v-for="metric in metrics" :key="metric.key">
              <th scope="row">{{ metric.label }}</th>
              <td v-for="entry in years" :key="entry.year" class="numeric">{{ metric.format(entry[metric.key]) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
    <p v-else class="empty-state">Für dieses Wertpapier sind keine Jahreskennzahlen hinterlegt.</p>
  </section>
</template>

<style scoped>
.financial-card { overflow: hidden; }
.financial-heading { padding: 18px; }
.financial-heading p { margin-top: 3px; }
.financial-chart { padding-inline: 8px; }
.financial-scroll { overflow-x: auto; }
.financial-scroll table { min-width: max-content; }
.financial-scroll tbody th { background: white; font-size: .86rem; }
@media (max-width: 520px) { .financial-heading { flex-wrap: wrap; } }
</style>
