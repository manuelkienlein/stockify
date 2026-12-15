<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import type { EChartsOption } from 'echarts'
import { longDate, percent, shortDate, tone } from '~/shared/utils/format'
import { decimalNumber, type ApiPortfolioHistory } from '~/features/portfolio/api/portfolio-api-model'
import { isStaleFxWarning, isStaleMarketWarning } from '~/features/portfolio/utils/display'
import { historyRange } from '~/features/portfolio/utils/portfolio-history'

const { baseCurrency, money } = usePortfolioCurrency()

const props = defineProps<{ year?: number; compact?: boolean }>()
const { assets, backendRevision, backendStatus, readHistory, refreshBackend, serverSummary, overview } = usePortfolio()
const periods = [
  { value: 3, label: '3 M' },
  { value: 12, label: '1 J' },
  { value: 60, label: '5 J' },
]
const route = useRoute()
const period = ref(
  periods.find((item) => !props.compact && !props.year && String(item.value) === route.query.months)?.value ?? 12,
)
const status = ref<'idle' | 'loading' | 'ready' | 'error'>('idle')
const metric = ref<'value' | 'monthlyChange' | 'income' | 'returnPct' | 'drawdownPct'>('value')
const display = ref<'bar' | 'line'>(props.compact ? 'bar' : 'line')
const barInterval = ref<'month' | 'year'>('month')
const history = shallowRef<ApiPortfolioHistory>()
const reload = ref(0)
const asOf = computed(() => serverSummary.value?.asOf)
const firstBookingDate = computed(() => {
  const first = overview.value?.firstBookingDate
  return first && asOf.value && first <= asOf.value ? first : undefined
})
const range = computed(() =>
  asOf.value && firstBookingDate.value
    ? historyRange(asOf.value, period.value, firstBookingDate.value, props.year)
    : undefined,
)

watch(
  [() => range.value?.from, () => range.value?.to, backendRevision, reload],
  async ([from, to], _, onCleanup) => {
    history.value = undefined
    status.value = 'idle'
    if (import.meta.server || !from || !to) return

    const controller = new AbortController()
    onCleanup(() => controller.abort())
    status.value = 'loading'
    try {
      const result = await readHistory(from, to, controller.signal)
      if (controller.signal.aborted) return
      history.value = result
      status.value = 'ready'
    } catch {
      if (!controller.signal.aborted) status.value = 'error'
    }
  },
  { immediate: true },
)

const points = computed(() => history.value?.points ?? [])
const carriedPrices = computed(() => {
  const warnings = history.value?.warnings.filter((item) => isStaleMarketWarning(item) || isStaleFxWarning(item)) ?? []
  if (!warnings.length) return []
  const names = new Map(assets.value.map((asset) => [asset.id, asset.name]))
  return warnings
    .filter(
      (item) =>
        !props.compact ||
        !serverSummary.value?.warnings.some(
          (current) => current.code === item.code && current.instrumentId === item.instrumentId,
        ),
    )
    .sort((a, b) => a.date.localeCompare(b.date))
    .map((item) => ({
      name: item.instrumentId && names.get(item.instrumentId),
      type: isStaleFxWarning(item) ? 'Wechselkurs' : 'Wertpapierkurs',
      date: item.date,
    }))
})
const returnRestarts = computed(
  () => history.value?.warnings.filter((item) => item.code === 'RETURN_RESTART').map((item) => item.date) ?? [],
)
const gaps = computed(() => points.value.filter((point) => !point.complete))
const lastPoint = computed(() => points.value.at(-1))
const hasInvestedMark = computed(() =>
  points.value.some((point) => point.complete && (decimalNumber(point.marketValue) ?? 0) > 0),
)
const stats = computed(() => history.value?.statistics)
const labels = {
  value: 'Vermögen',
  monthlyChange: 'Monatsänderung',
  income: 'Zinsen & Dividenden',
  returnPct: 'Rendite',
  drawdownPct: 'Drawdown',
} as const
const colors = { value: '#6347eb', cash: '#077e70', contributions: '#546989', negative: '#c94360' } as const
const monthFormat = new Intl.DateTimeFormat('de-DE', { month: 'short', year: '2-digit', timeZone: 'UTC' })
const monthLabel = (date: string) => monthFormat.format(new Date(`${date}T00:00:00Z`))
const monthly = computed(() => {
  const months = new Map<string, { end: ApiPortfolioHistory['points'][number]; dividends: number; interest: number }>()
  for (const point of points.value) {
    const key = point.date.slice(0, 7)
    const month = months.get(key) ?? { end: point, dividends: 0, interest: 0 }
    month.end = point
    month.dividends += decimalNumber(point.dividends ?? null) ?? 0
    month.interest += decimalNumber(point.interest ?? null) ?? 0
    months.set(key, month)
  }
  return [...months.values()]
})
const valueBars = computed(() => {
  const monthEnds = monthly.value.map(({ end }) => end)
  if (barInterval.value === 'month') return monthEnds

  const years = new Map(monthEnds.map((point) => [point.date.slice(0, 4), point]))
  return [...years.values()]
})
const monthlyChange = computed(() => {
  let start = points.value[0]
  return monthly.value.map(({ end }) => {
    const opening = start?.complete ? decimalNumber(start.value) : null
    const closing = end.complete ? decimalNumber(end.value) : null
    const change = start?.date !== end.date && opening !== null && closing !== null ? closing - opening : null
    start = end
    return change
  })
})
const hasIncomeData = computed(() => points.value.some((point) => point.dividends != null && point.interest != null))
const incomeReceived = computed(() => monthly.value.some((month) => month.dividends !== 0 || month.interest !== 0))
const isValueBar = computed(() => metric.value === 'value' && display.value === 'bar')
const monetary = computed(
  () => metric.value === 'value' || metric.value === 'monthlyChange' || metric.value === 'income',
)
const riskValues = computed(() => ({
  returnPct: points.value.map((point) => decimalNumber(point.returnPct)),
  drawdownPct: points.value.map((point) => decimalNumber(point.drawdownPct)),
}))
const metricChoices = computed(() => [
  'value' as const,
  ...(!props.year && (monthlyChange.value.some((value) => value !== null) || metric.value === 'monthlyChange')
    ? ['monthlyChange' as const]
    : []),
  ...(!props.year && hasIncomeData.value ? ['income' as const] : []),
  ...(['returnPct', 'drawdownPct'] as const).filter(
    (key) => hasInvestedMark.value && riskValues.value[key].filter((point) => point !== null).length > 1,
  ),
])
watch(metricChoices, (choices) => {
  if (status.value === 'ready' && !choices.includes(metric.value)) metric.value = 'value'
})

const legend = computed(() => {
  if (metric.value === 'income')
    return [
      { label: 'Dividenden', color: colors.value, dashed: false },
      { label: 'Zinsen', color: colors.cash, dashed: false },
    ]
  if (metric.value !== 'value') return []
  if (isValueBar.value)
    return [
      hasInvestedMark.value
        ? { label: 'Depotwert', color: colors.value, dashed: false }
        : { label: 'Verrechnungskonto', color: colors.cash, dashed: false },
    ]
  return [
    ...(hasInvestedMark.value ? [{ label: 'Depotwert', color: colors.value, dashed: false }] : []),
    { label: 'Verrechnungskonto', color: colors.cash, dashed: false },
    { label: 'Nettoeinzahlungen', color: colors.contributions, dashed: true },
  ]
})

const chartLabel = computed(() => {
  if (isValueBar.value) {
    const interval = barInterval.value === 'month' ? 'Monatliche' : 'Jährliche'
    return `${interval} ${hasInvestedMark.value ? 'Depotwerte' : 'Kontostände'} als Balken`
  }
  if (metric.value === 'income') return 'Monatlich gebuchte Zinsen und Dividenden als Balken'
  if (metric.value === 'monthlyChange') return 'Monatliche Veränderung des Depotwerts als Balken'
  return `Tageswerte für ${labels[metric.value]} als Linie`
})

function line(name: string, values: (number | null)[], color: string, style?: 'step' | 'dashed') {
  return {
    type: 'line' as const,
    name,
    data: values,
    connectNulls: false,
    showSymbol: true,
    symbol: 'circle',
    symbolSize: (_value: unknown, params: { dataIndex: number }) =>
      values[params.dataIndex - 1] == null && values[params.dataIndex + 1] == null ? 6 : 0,
    step: style ? ('end' as const) : (false as const),
    lineStyle: {
      width: style === 'dashed' ? 1.8 : 2.4,
      color,
      type: style === 'dashed' ? ('dashed' as const) : ('solid' as const),
    },
    itemStyle: { color },
  }
}

const chart = computed<EChartsOption>(() => {
  let series: NonNullable<EChartsOption['series']>
  let dates = points.value.map((point) => point.date)
  let formatDate = shortDate
  let bars = false
  const view = metric.value

  if (isValueBar.value) {
    bars = true
    dates = valueBars.value.map((point) => point.date)
    formatDate = barInterval.value === 'month' ? monthLabel : (date) => date.slice(0, 4)
    series = [
      {
        type: 'bar',
        name: hasInvestedMark.value ? 'Depotwert' : 'Verrechnungskonto',
        barMaxWidth: 42,
        itemStyle: { color: hasInvestedMark.value ? colors.value : colors.cash },
        data: valueBars.value.map((point) =>
          hasInvestedMark.value ? (point.complete ? decimalNumber(point.value) : null) : decimalNumber(point.cash),
        ),
      },
    ]
  } else if (view === 'monthlyChange' || view === 'income') {
    bars = true
    dates = monthly.value.map(({ end }) => end.date)
    formatDate = monthLabel
    series =
      view === 'income'
        ? [
            {
              type: 'bar',
              name: 'Dividenden',
              stack: 'income',
              barMaxWidth: 42,
              data: monthly.value.map((month) => month.dividends),
              itemStyle: { color: colors.value },
            },
            {
              type: 'bar',
              name: 'Zinsen',
              stack: 'income',
              barMaxWidth: 42,
              data: monthly.value.map((month) => month.interest),
              itemStyle: { color: colors.cash },
            },
          ]
        : [
            {
              type: 'bar',
              name: labels.monthlyChange,
              barMaxWidth: 42,
              data: monthlyChange.value.map((value) => ({
                value,
                itemStyle: { color: value !== null && value < 0 ? colors.negative : colors.cash },
              })),
            },
          ]
  } else if (view === 'value') {
    series = [
      ...(hasInvestedMark.value
        ? [
            line(
              'Depotwert',
              points.value.map((point) => (point.complete ? decimalNumber(point.value) : null)),
              colors.value,
            ),
          ]
        : []),
      line(
        'Verrechnungskonto',
        points.value.map((point) => decimalNumber(point.cash)),
        colors.cash,
        'step',
      ),
      line(
        'Nettoeinzahlungen',
        points.value.map((point) => decimalNumber(point.netContributions)),
        colors.contributions,
        'dashed',
      ),
    ]
  } else {
    series = [line(labels[view], riskValues.value[view], colors.value)]
  }

  return {
    animationDuration: 200,
    tooltip: {
      trigger: 'axis',
      confine: true,
      valueFormatter: (value) =>
        typeof value === 'number' ? (monetary.value ? money(value) : percent(value, 2)) : '–',
    },
    grid: { top: 12, right: 12, bottom: 8, left: 8, outerBoundsMode: 'same' },
    xAxis: {
      type: 'category',
      boundaryGap: bars || dates.length === 1,
      data: dates,
      axisLabel: { hideOverlap: true, formatter: formatDate },
    },
    yAxis: {
      type: 'value',
      scale: !bars,
      axisLabel: { formatter: (value: number) => (monetary.value ? money(value, 0) : percent(value, 1)) },
      splitLine: { lineStyle: { type: 'dashed' } },
    },
    series,
  }
})
</script>

<template>
  <section class="surface history-panel" :class="{ 'history-panel-compact': compact }">
    <header class="surface-heading">
      <div>
        <h2>Vermögensentwicklung</h2>
        <p v-if="range">
          {{ longDate(history?.from ?? range.from) }} – {{ longDate(history?.to ?? range.to) }} · {{ baseCurrency }}
        </p>
      </div>
      <div
        v-if="!year && firstBookingDate"
        class="choice-bar"
        role="group"
        aria-label="Zeitraum der Vermögensentwicklung"
      >
        <button
          v-for="item in periods"
          :key="item.value"
          type="button"
          :aria-pressed="period === item.value"
          @click="period = item.value"
        >
          {{ item.label }}
        </button>
      </div>
    </header>
    <div v-if="!asOf" class="empty-state history-empty">
      <template v-if="backendStatus === 'error'">
        <p role="status">Die Buchungen konnten nicht abgerufen werden.</p>
        <UButton size="sm" color="neutral" variant="outline" label="Erneut laden" @click="refreshBackend" />
      </template>
      <p v-else role="status">Buchungen werden geladen …</p>
    </div>
    <div v-else-if="!firstBookingDate" class="empty-state history-empty">
      <p>
        Importiere deinen Trade-Republic-Export, um den Saldo des Verrechnungskontos und die Nettoeinzahlungen im
        Zeitverlauf zu sehen.
      </p>
      <UButton :to="pagePaths.importTransactions" icon="i-lucide-upload" size="sm" label="CSV importieren" />
    </div>
    <div v-else-if="status === 'error'" class="empty-state history-empty">
      <p role="status">Der Vermögensverlauf konnte nicht geladen werden.</p>
      <UButton size="sm" color="neutral" variant="outline" label="Erneut laden" @click="reload++" />
    </div>
    <p v-else-if="range && (status === 'idle' || status === 'loading')" class="empty-state" role="status">
      Vermögensverlauf wird geladen …
    </p>
    <template v-else-if="lastPoint">
      <details v-if="carriedPrices.length" class="my-3 rounded-lg bg-amber-50 p-3 text-sm text-amber-950">
        <summary class="cursor-pointer font-medium">
          Kurse älter als vier Tage berücksichtigt · erstmals am {{ longDate(carriedPrices[0]!.date) }}
        </summary>
        <p class="mt-2">
          Bis zum nächsten Kurs gilt der letzte bekannte Wert. Hier siehst du den ersten betroffenen Tag je Position.
        </p>
        <ul class="mt-2 max-h-32 overflow-auto" tabindex="0" aria-label="Ältere Kurse im Zeitraum">
          <li v-for="(item, index) in carriedPrices" :key="index">
            {{ longDate(item.date) }} · {{ item.type }}<template v-if="item.name"> · {{ item.name }}</template>
          </li>
        </ul>
      </details>
      <details v-if="gaps.length" class="my-3 rounded-lg bg-amber-50 p-3 text-sm text-amber-950">
        <summary class="cursor-pointer font-medium">
          {{ gaps.length === 1 ? '1 Tag ohne Bewertung' : gaps.length + ' Tage ohne Bewertung' }} · ab
          {{ longDate(gaps[0]!.date) }}
        </summary>
        <p class="mt-2">
          Für diese Tage fehlt eine Bewertung in {{ baseCurrency }} oder der Bestand ist unklar. Die Kurve setzt wieder
          ein, sobald eine Bewertung möglich ist.
        </p>
        <ul class="mt-2 flex max-h-32 flex-wrap gap-3 overflow-auto" tabindex="0" aria-label="Tage ohne Bewertung">
          <li v-for="gap in gaps" :key="gap.date">{{ longDate(gap.date) }}</li>
        </ul>
      </details>
      <p v-if="returnRestarts.length && !compact" class="my-3 text-sm text-amber-950" role="status">
        Rendite und Drawdown beginnen am {{ returnRestarts.map(longDate).join(', ') }} neu. Für den gesamten Zeitraum
        fehlt eine durchgehende Berechnungsgrundlage.
      </p>
      <dl v-if="!compact" class="history-metrics">
        <div>
          <dt>Verrechnungskonto</dt>
          <dd>{{ money(decimalNumber(lastPoint.cash)) }}</dd>
        </div>
        <div>
          <dt>Nettoeinzahlungen</dt>
          <dd>{{ money(decimalNumber(lastPoint.netContributions)) }}</dd>
        </div>
        <template v-if="hasInvestedMark && stats">
          <div>
            <dt>Depotwert am Stichtag</dt>
            <dd>{{ money(decimalNumber(stats.closingValue)) }}</dd>
          </div>
          <div>
            <dt>Zeitgewichtete Rendite</dt>
            <dd :class="tone(decimalNumber(stats.returnPct))">
              {{ percent(decimalNumber(stats.returnPct), 2, true) }}
            </dd>
          </div>
          <div>
            <dt>Maximaler Drawdown</dt>
            <dd :class="tone(decimalNumber(stats.maxDrawdown))">{{ percent(decimalNumber(stats.maxDrawdown)) }}</dd>
          </div>
          <div>
            <dt>Volatilität p. a.</dt>
            <dd>{{ percent(decimalNumber(stats.volatility)) }}</dd>
            <small>{{ stats.volatilityMonths }} vollständige Monatsrenditen</small>
          </div>
          <template v-if="year">
            <div>
              <dt>Anfangswert</dt>
              <dd>{{ money(decimalNumber(stats.openingValue)) }}</dd>
            </div>
            <div>
              <dt>Ergebnis nach Geldflüssen</dt>
              <dd :class="tone(decimalNumber(stats.profit))">{{ money(decimalNumber(stats.profit)) }}</dd>
            </div>
          </template>
        </template>
      </dl>
      <div v-if="!compact" class="history-controls">
        <div v-if="metricChoices.length > 1" class="choice-bar" role="group" aria-label="Zeitreihe auswählen">
          <button
            v-for="key in metricChoices"
            :key="key"
            type="button"
            :aria-pressed="metric === key"
            @click="metric = key"
          >
            {{ labels[key] }}
          </button>
        </div>
        <div v-if="!year && metric === 'value'" class="history-display">
          <div class="choice-bar" role="group" aria-label="Darstellung der Vermögensentwicklung">
            <button type="button" :aria-pressed="display === 'bar'" @click="display = 'bar'">Balken</button>
            <button type="button" :aria-pressed="display === 'line'" @click="display = 'line'">Linie</button>
          </div>
          <div v-if="isValueBar" class="choice-bar" role="group" aria-label="Intervall der Balken">
            <button type="button" :aria-pressed="barInterval === 'month'" @click="barInterval = 'month'">
              Monatlich
            </button>
            <button type="button" :aria-pressed="barInterval === 'year'" @click="barInterval = 'year'">Jährlich</button>
          </div>
        </div>
      </div>
      <EChart :option="chart" :height="compact ? 235 : 300" :label="chartLabel" />
      <ul v-if="legend.length" class="history-legend" aria-label="Diagrammreihen">
        <li v-for="item in legend" :key="item.label">
          <span :class="{ dashed: item.dashed }" :style="{ borderColor: item.color }" />{{ item.label }}
        </li>
      </ul>
      <p v-if="metric === 'income'" class="history-caption">
        {{
          incomeReceived
            ? 'Gebuchte Zinsen und Dividenden je Monat im gewählten Zeitraum.'
            : 'Im gewählten Zeitraum sind keine Zinsen oder Dividenden gebucht.'
        }}
      </p>
      <p v-else-if="metric === 'monthlyChange'" class="history-caption">
        Veränderung zwischen den Stichtagen einschließlich Ein- und Auszahlungen. Die erste Periode beginnt am
        Startdatum der Auswahl.
      </p>
      <p v-else-if="isValueBar" class="history-caption">
        {{ barInterval === 'month' ? 'Werte am Monatsende.' : 'Werte am Jahresende.' }} Der laufende Zeitraum endet am
        Stichtag.
      </p>
      <p v-else-if="metric === 'returnPct'" class="history-caption">
        Die zeitgewichtete Rendite rechnet Ein- und Auszahlungen heraus.
      </p>
      <p v-if="metric === 'value' && !hasInvestedMark" class="history-caption">
        Depotwerte erscheinen, sobald Kurse in {{ baseCurrency }} für die gehaltenen Positionen vorliegen.
      </p>
      <NuxtLink
        v-if="compact"
        class="mt-3 inline-flex items-center gap-1 text-sm font-medium text-primary"
        :to="{ path: pagePaths.performance, query: { months: period } }"
        >Performance öffnen <UIcon name="i-lucide-arrow-right"
      /></NuxtLink>
    </template>
    <p v-else class="empty-state">Für den gewählten Zeitraum liegen keine Daten vor.</p>
  </section>
</template>

<style scoped>
.history-panel {
  margin-block: 0 18px;
  padding: 18px 20px;
  min-width: 0;
}
.history-panel-compact {
  margin: 0;
}
.history-panel .surface-heading {
  gap: 0.75rem;
  align-items: flex-start;
  flex-wrap: wrap;
  margin-bottom: 12px;
}
.history-metrics {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(126px, 100%), 1fr));
  gap: 12px;
  margin-block: 12px 16px;
}
.history-metrics div {
  min-width: 0;
  border-top: 1px solid var(--line);
  padding-top: 10px;
}
.history-metrics dt,
.history-metrics small {
  color: var(--muted);
  font-size: 0.79rem;
}
.history-metrics dd {
  font-size: clamp(16px, 2vw, 23px);
  font-weight: 670;
  font-variant-numeric: tabular-nums;
}
.history-controls,
.history-display {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 7px;
}
.history-controls {
  justify-content: space-between;
  margin-bottom: 10px;
}
.history-empty {
  display: grid;
  justify-items: center;
  gap: 12px;
}
.history-legend {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 14px;
  justify-content: center;
  color: var(--muted);
  font-size: 0.78rem;
}
.history-legend li {
  display: flex;
  align-items: center;
  gap: 5px;
}
.history-legend span {
  width: 15px;
  border-top: 2px solid;
}
.history-legend span.dashed {
  border-top-style: dashed;
}
.history-caption {
  color: var(--muted);
  font-size: 0.8rem;
  margin-top: 12px;
}
</style>
