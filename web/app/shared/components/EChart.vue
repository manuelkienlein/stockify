<script setup lang="ts">
import { init, use } from 'echarts/core'
import type { ECharts, EChartsCoreOption } from 'echarts/core'
import { BarChart, CandlestickChart, LineChart, PieChart, ScatterChart } from 'echarts/charts'
import {
  AriaComponent,
  DataZoomComponent,
  GridComponent,
  LegendComponent,
  MarkLineComponent,
  MarkPointComponent,
  TooltipComponent,
} from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

use([
  BarChart,
  CandlestickChart,
  LineChart,
  PieChart,
  ScatterChart,
  AriaComponent,
  DataZoomComponent,
  GridComponent,
  LegendComponent,
  MarkLineComponent,
  MarkPointComponent,
  TooltipComponent,
  CanvasRenderer,
])

type CategoryRange = readonly [number, number]

const props = withDefaults(
  defineProps<{
    option: EChartsCoreOption
    height?: number | string
    label?: string
    categoryCount?: number
    selectedRange?: CategoryRange
  }>(),
  { height: 280, label: 'Diagramm' },
)
const emit = defineEmits<{
  selectRange: [range: CategoryRange]
  previewRange: [range: CategoryRange | null]
}>()
const element = useTemplateRef<HTMLDivElement>('element')
const wrapperHeight = computed(() => (typeof props.height === 'number' ? `${props.height}px` : props.height))
const selectionStyle = shallowRef<{ left: string; width: string }>()
let drag: { pointerId: number; target: Element; x: number; start: number; preview?: CategoryRange } | undefined
let chart: ECharts | undefined
let observer: ResizeObserver | undefined

function renderSelection() {
  const range = drag?.preview ?? props.selectedRange
  selectionStyle.value = undefined
  if (!chart || !range || !props.categoryCount || range[1] >= props.categoryCount) return

  const first = chart.convertToPixel({ xAxisIndex: 0 }, range[0])
  const last = chart.convertToPixel({ xAxisIndex: 0 }, range[1])
  if (typeof first !== 'number' || typeof last !== 'number' || !Number.isFinite(first + last)) return

  selectionStyle.value = { left: `${Math.min(first, last)}px`, width: `${Math.max(1, Math.abs(last - first))}px` }
}

function render() {
  chart?.setOption(
    { textStyle: { fontFamily: 'Inter Variable, Inter, system-ui, sans-serif' }, ...props.option },
    { notMerge: true },
  )
  renderSelection()
}

function chartPoint(event: PointerEvent): [number, number] {
  const bounds = element.value?.getBoundingClientRect()
  return bounds ? [event.clientX - bounds.left, event.clientY - bounds.top] : [0, 0]
}

function categoryAt(x: number) {
  if (!chart || !props.categoryCount) return undefined
  const category = chart.convertFromPixel({ xAxisIndex: 0 }, x)
  if (typeof category !== 'number' || !Number.isFinite(category)) return undefined
  return Math.max(0, Math.min(props.categoryCount - 1, Math.round(category)))
}

function startDrag(event: PointerEvent) {
  if (!chart || !props.categoryCount || props.categoryCount < 2 || event.button !== 0 || !event.isPrimary) return
  const point = chartPoint(event)
  if (!chart.containPixel({ gridIndex: 0 }, point)) return
  const start = categoryAt(point[0])
  if (start === undefined || !(event.target instanceof Element)) return

  event.target.setPointerCapture(event.pointerId)
  drag = { pointerId: event.pointerId, target: event.target, x: point[0], start }
}

function updateDrag(event: PointerEvent) {
  if (!drag || drag.pointerId !== event.pointerId) return
  const [x] = chartPoint(event)
  if (!drag.preview && Math.abs(x - drag.x) < 5) return
  const end = categoryAt(x)
  if (end === undefined) return

  const range = [Math.min(drag.start, end), Math.max(drag.start, end)] as const
  if (drag.preview?.[0] === range[0] && drag.preview[1] === range[1]) return
  drag.preview = range
  emit('previewRange', range)
  renderSelection()
}

function stopDrag(event?: PointerEvent, commit = false) {
  if (!drag || (event && drag.pointerId !== event.pointerId)) return
  if (commit && event) updateDrag(event)

  const { pointerId, target, preview } = drag
  drag = undefined
  if (target.hasPointerCapture(pointerId)) target.releasePointerCapture(pointerId)
  if (commit && preview && preview[0] !== preview[1]) emit('selectRange', preview)
  if (preview) emit('previewRange', null)
  renderSelection()
}

onMounted(() => {
  if (!element.value) return
  chart = init(element.value, undefined, { renderer: 'canvas' })
  render()
  observer = new ResizeObserver(() => {
    chart?.resize()
    renderSelection()
  })
  observer.observe(element.value)
})

watch(() => props.option, render)
watch(() => props.selectedRange, renderSelection)
watch(
  () => props.categoryCount,
  () => stopDrag(),
)

onBeforeUnmount(() => {
  stopDrag()
  observer?.disconnect()
  chart?.dispose()
})
</script>

<template>
  <div
    class="echart"
    :class="{ 'echart--range': categoryCount && categoryCount > 1 }"
    :style="{ height: wrapperHeight }"
    role="img"
    :aria-label="label"
    @pointerdown="startDrag"
    @pointermove="updateDrag"
    @pointerup="stopDrag($event, true)"
    @pointercancel="stopDrag($event)"
    @lostpointercapture="stopDrag($event)"
  >
    <div ref="element" class="echart-canvas" />
    <div v-if="selectionStyle" class="echart-selection" :style="selectionStyle" aria-hidden="true" />
  </div>
</template>

<style scoped>
.echart {
  position: relative;
  width: 100%;
  min-width: 0;
}
.echart--range {
  touch-action: pan-y;
  cursor: crosshair;
}
.echart-canvas {
  width: 100%;
  height: 100%;
}
.echart-selection {
  position: absolute;
  top: var(--range-top, 0px);
  bottom: var(--range-bottom, 0px);
  pointer-events: none;
  background: #6548ec20;
  border-inline: 1px solid #6548ecab;
}
</style>
