<script setup lang="ts">
import type { EChartsOption } from 'echarts'
import { longDate, percent, tone } from '~/shared/utils/format'
import type { PricePoint } from '~/shared/domain/portfolio-data'
import { chartDate, periodStartDate, researchColors as colors } from '~/features/research/utils/research'
import { drawdownInRange } from '~/features/research/utils/research-drawdown'

const props = defineProps<{ quotes: PricePoint[]; marketSource?: string }>()
const presets = [
  { value: 'ALL', label: 'Gesamte Historie' },
  { value: '1M', label: '1 Monat' },
  { value: '1Y', label: '1 Jahr' },
  { value: '3Y', label: '3 Jahre' },
] as const
type Preset = (typeof presets)[number]['value']

const selected = ref<Preset | 'custom'>('ALL')
const customFrom = ref('')
const customTo = ref('')
const firstDate = computed(() => props.quotes[0]?.date ?? '')
const lastDate = computed(() => props.quotes.at(-1)?.date ?? '')

const comparisons = computed(() =>
  presets.map((preset) => {
    const from = lastDate.value ? (periodStartDate(lastDate.value, preset.value) ?? firstDate.value) : ''
    return {
      ...preset,
      from,
      covered: Boolean(firstDate.value && firstDate.value <= from),
      drawdown: drawdownInRange(props.quotes, from, lastDate.value),
    }
  }),
)

const activePreset = computed(() => comparisons.value.find((preset) => preset.value === selected.value))
const customError = computed(
  () =>
    selected.value === 'custom' &&
    (!customFrom.value ||
      !customTo.value ||
      customFrom.value < firstDate.value ||
      customTo.value > lastDate.value ||
      customFrom.value > customTo.value),
)
const drawdown = computed(
  () => activePreset.value?.drawdown ?? drawdownInRange(props.quotes, customFrom.value, customTo.value),
)
const firstPoint = computed(() => drawdown.value.points[0])
const lastPoint = computed(() => drawdown.value.points.at(-1))

function chooseCustomRange() {
  if (selected.value === 'custom') return
  customFrom.value = firstPoint.value?.date ?? firstDate.value
  customTo.value = lastPoint.value?.date ?? lastDate.value
  selected.value = 'custom'
}

const options = computed<EChartsOption>(() => ({
  animationDuration: 220,
  tooltip: {
    trigger: 'axis',
    confine: true,
    valueFormatter: (value) => (typeof value === 'number' ? percent(value, 2) : '–'),
  },
  grid: { top: 15, left: 64, right: 18, bottom: 42 },
  xAxis: {
    type: 'category',
    data: drawdown.value.points.map((point) => point.date),
    boundaryGap: false,
    axisLabel: { color: colors.label, hideOverlap: true, formatter: chartDate, margin: 12 },
    axisTick: { show: false },
    axisLine: { lineStyle: { color: colors.grid }, onZero: false },
  },
  yAxis: {
    type: 'value',
    min: drawdown.value.maximum === 0 ? -1 : undefined,
    max: 0,
    splitNumber: 4,
    axisLabel: { color: colors.label, formatter: (value: number) => percent(value, 1) },
    splitLine: { lineStyle: { color: colors.grid, type: 'dashed' } },
  },
  series: [
    {
      type: 'line',
      name: 'Drawdown',
      showSymbol: false,
      data: drawdown.value.points.map((point) => point.drawdownPct),
      lineStyle: { width: 2, color: colors.loss },
      itemStyle: { color: colors.loss },
      areaStyle: { color: '#f5cbdb' },
    },
  ],
}))
</script>

<template>
  <section class="surface drawdown-card">
    <header class="surface-heading">
      <div>
        <h2>Historischer Drawdown</h2>
        <p>
          Rückgang vom bisherigen Höchststand im gewählten Zeitraum.<template v-if="marketSource">
            Kursquelle {{ marketSource }}.</template
          >
        </p>
      </div>
    </header>

    <div class="drawdown-presets" role="group" aria-label="Maximaler Drawdown nach Zeitraum">
      <button
        v-for="preset in comparisons"
        :key="preset.value"
        type="button"
        :aria-pressed="selected === preset.value"
        @click="selected = preset.value"
      >
        <span>{{ preset.label }}</span>
        <strong :class="tone(preset.covered ? preset.drawdown.maximum : null)">{{
          percent(preset.covered ? preset.drawdown.maximum : null)
        }}</strong>
        <small v-if="!preset.covered">Historie zu kurz</small>
      </button>
    </div>

    <div class="drawdown-controls">
      <UButton
        variant="outline"
        color="neutral"
        size="sm"
        icon="i-lucide-calendar"
        :aria-pressed="selected === 'custom'"
        @click="chooseCustomRange"
      >
        Eigener Zeitraum
      </UButton>
      <div v-if="selected === 'custom'" class="drawdown-dates">
        <label>Startdatum <input v-model="customFrom" type="date" :min="firstDate" :max="lastDate" /></label>
        <label>Enddatum <input v-model="customTo" type="date" :min="firstDate" :max="lastDate" /></label>
      </div>
    </div>

    <p v-if="customError" class="empty-state" role="status">
      Wähle einen gültigen Zeitraum innerhalb der Kurshistorie.
    </p>
    <template v-else-if="drawdown.maximum !== null && firstPoint && lastPoint">
      <dl class="drawdown-metrics">
        <div>
          <dt>Größter Rückgang</dt>
          <dd :class="tone(drawdown.maximum)">{{ percent(drawdown.maximum) }}</dd>
        </div>
        <div>
          <dt>Abstand zum Hoch am letzten Kurstag</dt>
          <dd :class="tone(lastPoint.drawdownPct)">{{ percent(lastPoint.drawdownPct) }}</dd>
        </div>
        <div>
          <dt>Dargestellte Kurstage</dt>
          <dd>{{ longDate(firstPoint.date) }} bis {{ longDate(lastPoint.date) }}</dd>
        </div>
      </dl>
      <p v-if="activePreset && !activePreset.covered" class="drawdown-note" role="status">
        Für {{ activePreset.label }} reicht die Kurshistorie nicht aus. Das Diagramm zeigt die verfügbaren Daten.
      </p>
      <EChart :option="options" :height="270" label="Rückgang vom jeweiligen Höchststand im gewählten Zeitraum" />
    </template>
    <p v-else class="empty-state" role="status">
      Für einen Drawdown werden mindestens zwei Schlusskurse im Zeitraum benötigt.
    </p>
  </section>
</template>

<style scoped>
.drawdown-card {
  min-width: 0;
  padding: 18px;
}
.drawdown-card h2 + p {
  margin-top: 3px;
}
.drawdown-presets {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(130px, 1fr));
  gap: 8px;
  margin-block: 14px;
}
.drawdown-presets button {
  display: grid;
  align-content: start;
  gap: 4px;
  padding: 10px 12px;
  text-align: left;
  background: #f7f8fb;
  border: 1px solid var(--line);
  border-radius: 8px;
}
.drawdown-presets button:hover,
.drawdown-presets button[aria-pressed='true'] {
  background: #f2efff;
  border-color: #bfb2f8;
}
.drawdown-presets strong,
.drawdown-metrics dd {
  font-variant-numeric: tabular-nums;
  font-weight: 680;
}
.drawdown-presets span,
.drawdown-presets small,
.drawdown-metrics dt,
.drawdown-note {
  color: var(--muted);
  font-size: 0.79rem;
}
.drawdown-controls,
.drawdown-dates,
.drawdown-metrics {
  display: flex;
  flex-wrap: wrap;
  align-items: end;
  gap: 8px 18px;
}
.drawdown-dates label {
  display: grid;
  gap: 3px;
  color: var(--muted);
  font-size: 0.79rem;
}
.drawdown-dates input {
  padding: 4px 8px;
  border: 1px solid var(--line);
  border-radius: 6px;
  color: var(--ink);
}
.drawdown-metrics {
  margin-block: 14px 6px;
}
.drawdown-note {
  margin: 4px 0 6px;
}
@media (max-width: 460px) {
  .drawdown-card {
    padding: 13px;
  }
}
</style>
