<script setup lang="ts">
import type { EChartsOption } from 'echarts'
import { calculateAssetDividends, type DividendGrouping } from '~/features/research/utils/asset-dividends'
import { longDate } from '~/shared/utils/format'
import type { Asset, Transaction } from '~/shared/domain/portfolio-data'

const { baseCurrency, money } = usePortfolioCurrency()

const props = defineProps<{ asset: Asset; transactions: Transaction[] }>()
const grouping = ref<DividendGrouping>('month')
const view = ref<'payments' | 'cumulative'>('payments')
const allPayments = ref(false)
const dividends = computed(() => calculateAssetDividends(props.asset.id, props.transactions, grouping.value))
const payments = computed(() => (allPayments.value ? dividends.value.payments : dividends.value.payments.slice(0, 8)))
const last = computed(() => dividends.value.payments[0])
const monthFormat = new Intl.DateTimeFormat('de-DE', { month: 'short', year: '2-digit', timeZone: 'UTC' })
const fullMonthFormat = new Intl.DateTimeFormat('de-DE', { month: 'long', year: 'numeric', timeZone: 'UTC' })
const axisMoney = new Intl.NumberFormat('de-DE', { notation: 'compact', maximumFractionDigits: 1 })

function periodLabel(key: string, full = false) {
  if (key.length === 4) return key
  return (full ? fullMonthFormat : monthFormat).format(new Date(`${key}-01T00:00:00Z`))
}

const chartOptions = computed<EChartsOption>(() => {
  const showCumulative = view.value === 'cumulative'
  const keys = dividends.value.periods.map((period) => period.key)

  return {
    animationDuration: 220,
    grid: { top: 16, left: 60, right: 15, bottom: 36 },
    tooltip: {
      trigger: 'axis',
      confine: true,
      axisPointer: {
        type: showCumulative ? 'line' : 'shadow',
        label: { formatter: ({ value }) => periodLabel(String(value), true) },
      },
      valueFormatter: (value) => (typeof value === 'number' ? money(value) : '–'),
    },
    xAxis: {
      type: 'category',
      data: keys,
      axisTick: { show: false },
      axisLine: { lineStyle: { color: '#e7e9f1' } },
      axisLabel: { color: '#627087', hideOverlap: true, formatter: (key) => periodLabel(key) },
    },
    yAxis: {
      type: 'value',
      min: 0,
      splitNumber: 4,
      axisLabel: { color: '#627087', formatter: (value) => `${axisMoney.format(value)} ${baseCurrency.value}` },
      splitLine: { lineStyle: { color: '#edf0f5', type: 'dashed' } },
    },
    series: showCumulative
      ? [
          {
            type: 'line',
            name: 'Kumuliert brutto',
            data: dividends.value.periods.map((period) => period.cumulative),
            showSymbol: keys.length === 1,
            symbolSize: 8,
            lineStyle: { color: '#158879', width: 2.4 },
            itemStyle: { color: '#158879' },
            areaStyle: { color: '#15887922' },
          },
        ]
      : [
          {
            type: 'bar',
            name: 'Gebucht brutto',
            data: dividends.value.periods.map((period) => period.amount),
            barMaxWidth: 42,
            itemStyle: { color: '#7357ef', borderRadius: [4, 4, 0, 0] },
          },
        ],
  }
})
</script>

<template>
  <section class="surface dividend-card" aria-label="Dividendenzahlungen">
    <header class="surface-heading dividend-heading">
      <div>
        <h2>Dividendenzahlungen</h2>
        <p>Gebuchte Bruttobeträge für {{ asset.name }} in {{ baseCurrency }}.</p>
      </div>
      <span class="tag">Brutto</span>
    </header>

    <template v-if="last">
      <dl class="dividend-metrics">
        <div>
          <dt>Summe</dt>
          <dd>{{ money(dividends.total) }}</dd>
        </div>
        <div>
          <dt>Zahlungen</dt>
          <dd>{{ dividends.payments.length }}</dd>
        </div>
        <div>
          <dt>Letzte Buchung · {{ longDate(last.date) }}</dt>
          <dd>{{ money(last.amount) }}</dd>
        </div>
      </dl>

      <div class="dividend-controls">
        <div class="choice-bar" role="group" aria-label="Dividenden gruppieren">
          <button type="button" :aria-pressed="grouping === 'month'" @click="grouping = 'month'">Monate</button>
          <button type="button" :aria-pressed="grouping === 'year'" @click="grouping = 'year'">Jahre</button>
        </div>
        <div class="choice-bar" role="group" aria-label="Darstellung der Dividenden">
          <button type="button" :aria-pressed="view === 'payments'" @click="view = 'payments'">Zahlungen</button>
          <button type="button" :aria-pressed="view === 'cumulative'" @click="view = 'cumulative'">Kumuliert</button>
        </div>
      </div>

      <EChart
        :option="chartOptions"
        :height="235"
        :label="`${view === 'cumulative' ? 'Kumulierte Dividenden' : 'Dividendenzahlungen'} von ${asset.name} nach ${grouping === 'month' ? 'Monaten' : 'Jahren'}`"
      />
      <p class="dividend-note">Leere Monate oder Jahre im erfassten Zeitraum haben keine gebuchten Zahlungen.</p>

      <div class="dividend-history" role="region" aria-label="Gebuchte Dividenden" tabindex="0">
        <table class="data-table">
          <caption class="sr-only">
            Dividendenbuchungen für
            {{
              asset.name
            }}
          </caption>
          <thead>
            <tr>
              <th scope="col">Buchungsdatum</th>
              <th scope="col">Quelle</th>
              <th class="numeric" scope="col">Bruttobetrag</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="payment in payments" :key="payment.id">
              <td>{{ longDate(payment.date) }}</td>
              <td>{{ payment.reference?.startsWith('tr:') ? 'Trade Republic' : payment.source }}</td>
              <td class="numeric">{{ money(payment.amount) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <UButton
        v-if="dividends.payments.length > 8"
        type="button"
        color="neutral"
        variant="outline"
        size="sm"
        class="dividend-more"
        :aria-expanded="allPayments"
        @click="allPayments = !allPayments"
        >{{ allPayments ? 'Nur die letzten 8 Buchungen' : 'Ältere Buchungen anzeigen' }}</UButton
      >
    </template>

    <p v-else class="empty-state">Für dieses Wertpapier sind im gewählten Depot keine Dividendenzahlungen gebucht.</p>
  </section>
</template>

<style scoped>
.dividend-card {
  min-width: 0;
  padding: 18px;
}
.dividend-heading {
  align-items: flex-start;
}
.dividend-heading p {
  margin-top: 3px;
}
.dividend-metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin-block: 15px;
}
.dividend-metrics > div {
  padding: 9px 11px;
  border: 1px solid var(--line);
  border-radius: 8px;
  background: #faf9ff;
}
.dividend-metrics dt {
  color: var(--muted);
  font-size: 0.79rem;
}
.dividend-metrics dd {
  font-weight: 690;
  margin-top: 3px;
  font-size: clamp(1rem, 2.4vw, 1.25rem);
  color: var(--ink);
  font-variant-numeric: tabular-nums;
}
.dividend-controls {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.dividend-note {
  color: var(--muted);
  font-size: 0.79rem;
  margin-bottom: 12px;
}
.dividend-history {
  overflow-x: auto;
  position: relative;
  border: 1px solid var(--line);
  border-radius: 8px;
}
.dividend-history .data-table td,
.dividend-history .data-table th {
  white-space: nowrap;
}
.dividend-more {
  margin-top: 10px;
}
@media (max-width: 540px) {
  .dividend-card {
    padding: 13px;
  }
  .dividend-metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .dividend-metrics > :last-child {
    grid-column: 1 / -1;
  }
}
</style>
