import type { EChartsOption } from 'echarts'
import { buildHoldingHistory } from '../../portfolio/utils/investment-performance.ts'
import type { Asset, PricePoint, Transaction } from '../../../shared/domain/portfolio-data'
import { chartDate, chartPercent, researchColors as colors } from './research'
import type { comparePricePerformance } from './research-comparison'
import { numberFormat, money } from '../../../shared/utils/format'

interface ChartInput {
  currency: string
  asset: Asset
  assetTransactions: Transaction[]
  canShowCandles: boolean
  chartDates: string[]
  comparisonAsset: Asset | undefined
  comparisonPoints: ReturnType<typeof comparePricePerformance>
  comparisonVisible: boolean
  displayedQuotes: PricePoint[]
  holdingsVisible: boolean
  marketInstrument: string | undefined
  mode: 'candle' | 'line'
  movingAverages: Map<string, number | null>
  priceGrid: { top: number; left: number; right: number; bottom: number }
  showAverage: boolean
  trades: Transaction[]
  volumeVisible: boolean
}

export function priceChartOptions(input: ChartInput): EChartsOption {
  const quoteMoney = (value: number, decimals = 2) => money(value, decimals, input.currency)
  const currencyFormatter = (value: unknown) => (typeof value === 'number' ? quoteMoney(value) : '–')
  const compactVolume = new Intl.NumberFormat('de-DE', { notation: 'compact', maximumFractionDigits: 1 })
  const compactHoldings = new Intl.NumberFormat('de-DE', { notation: 'compact', maximumSignificantDigits: 4 })
  const holdingQuantity = new Intl.NumberFormat('de-DE', { maximumFractionDigits: 10 })
  const comparisonLineColor = '#3469ad'

  const prices = input.displayedQuotes
  const dates = input.chartDates
  const commonAxis = {
    type: 'category' as const,
    data: dates,
    axisLine: { lineStyle: { color: colors.grid } },
    axisTick: { show: false },
  }
  const dateLabels = { hideOverlap: true, color: colors.label, formatter: chartDate }
  const series: NonNullable<EChartsOption['series']> = []
  const instrument = input.marketInstrument

  if (input.comparisonVisible) {
    series.push(
      {
        type: 'line',
        name: input.asset?.name,
        showSymbol: false,
        data: input.comparisonPoints.map((point) => point.primaryReturnPct),
        lineStyle: { color: colors.portfolio, width: 2.4 },
        itemStyle: { color: colors.portfolio },
        tooltip: { valueFormatter: chartPercent },
        markLine: {
          silent: true,
          symbol: 'none',
          label: { show: false },
          lineStyle: { color: colors.label, opacity: 0.45 },
          data: [{ yAxis: 0 }],
        },
      },
      {
        type: 'line',
        name: input.comparisonAsset?.name,
        showSymbol: false,
        data: input.comparisonPoints.map((point) => point.comparisonReturnPct),
        lineStyle: { color: comparisonLineColor, width: 2.4, type: 'dashed' },
        itemStyle: { color: comparisonLineColor },
        tooltip: { valueFormatter: chartPercent },
      },
    )
  } else if (input.mode === 'candle' && input.canShowCandles) {
    series.push({
      type: 'candlestick',
      name: 'Kurs',
      data: prices.map((quote) =>
        quote.hasOhlc ? [quote.open, quote.close, quote.low, quote.high] : [null, null, null, null],
      ),
      dimensions: ['Eröffnung', 'Schluss', 'Tief', 'Hoch'],
      itemStyle: { color: '#199d80', color0: '#e17d87', borderColor: '#199d80', borderColor0: '#e17d87' },
      tooltip: { valueFormatter: currencyFormatter },
    })
    const closeOnly = prices.filter((quote) => !quote.hasOhlc)
    if (closeOnly.length) {
      series.push({
        type: 'scatter',
        name: 'Einzelkurs',
        data: closeOnly.map((quote) => [quote.date, quote.close]),
        symbolSize: 6,
        itemStyle: { color: colors.portfolio },
        tooltip: { valueFormatter: currencyFormatter },
      })
    }
  } else {
    series.push({
      type: 'line',
      name: 'Schlusskurs',
      data: prices.map((quote) => quote.close),
      showSymbol: prices.length === 1,
      lineStyle: { color: colors.portfolio, width: 2.4 },
      itemStyle: { color: colors.portfolio },
      areaStyle: {
        color: {
          type: 'linear',
          x: 0,
          y: 0,
          x2: 0,
          y2: 1,
          colorStops: [
            { offset: 0, color: '#765cf333' },
            { offset: 1, color: '#765cf306' },
          ],
        },
      },
      tooltip: { valueFormatter: currencyFormatter },
    })
  }

  if (input.holdingsVisible && instrument) {
    series.push({
      type: 'line',
      name: 'Bestand',
      yAxisIndex: 1,
      step: 'end',
      showSymbol: prices.length === 1,
      data: buildHoldingHistory(instrument, input.assetTransactions, prices).map((point) => point.quantity),
      lineStyle: { color: colors.real, width: 2.2 },
      itemStyle: { color: colors.real },
      tooltip: {
        valueFormatter: (value) => (typeof value === 'number' ? `${holdingQuantity.format(value)} Stück` : '–'),
      },
    })
  }

  if (!input.comparisonVisible && input.showAverage) {
    series.push({
      type: 'line',
      name: 'Gleitender Ø · 20 Datenpunkte',
      data: dates.map((date) => input.movingAverages.get(date) ?? null),
      showSymbol: false,
      connectNulls: false,
      lineStyle: { color: colors.inflation, width: 1.7, type: 'dashed' },
      itemStyle: { color: colors.inflation },
      tooltip: { valueFormatter: currencyFormatter },
    })
  }

  const factors = new Map(prices.map((quote) => [quote.date, quote.splitFactor ?? 1]))
  for (const type of ['buy', 'sell'] as const) {
    const items = input.trades.filter((trade) => trade.type === type)
    if (!items.length) continue

    series.push({
      type: 'scatter',
      name: type === 'buy' ? 'Kauf' : 'Verkauf',
      symbol: 'diamond',
      symbolSize: 10,
      itemStyle: { color: type === 'buy' ? '#6548ec' : '#dd8a43', borderColor: 'white', borderWidth: 1.5 },
      data: items.map((trade) => {
        const price = trade.price ?? (trade.quantity ? trade.amount / trade.quantity : null)
        return [trade.date, price === null ? null : price * (factors.get(trade.date) ?? 1)]
      }),
      tooltip: { valueFormatter: currencyFormatter },
      z: 5,
    })
  }

  if (input.volumeVisible) {
    series.push({
      type: 'bar',
      name: 'Volumen',
      xAxisIndex: 1,
      yAxisIndex: input.holdingsVisible ? 2 : 1,
      barMaxWidth: 10,
      data: prices.map((quote) => ({
        value: quote.hasVolume ? quote.volume : null,
        itemStyle: { color: quote.hasOhlc && quote.close < quote.open ? '#f2c8ce' : '#bde7df' },
      })),
      tooltip: { valueFormatter: (value) => (typeof value === 'number' ? numberFormat(value, 0) : '–') },
    })
  }

  return {
    animationDuration: 260,
    tooltip: { trigger: 'axis', confine: true, axisPointer: { type: 'cross' } },
    axisPointer: { link: [{ xAxisIndex: 'all' }] },
    grid: [
      input.priceGrid,
      ...(input.volumeVisible
        ? [{ height: 65, bottom: 34, right: input.priceGrid.right, left: input.priceGrid.left }]
        : []),
    ],
    xAxis: [
      { ...commonAxis, axisLabel: { ...dateLabels, show: !input.volumeVisible } },
      ...(input.volumeVisible ? [{ ...commonAxis, axisLabel: dateLabels, gridIndex: 1 }] : []),
    ],
    yAxis: [
      {
        type: 'value',
        position: 'left',
        scale: true,
        axisLabel: {
          color: colors.label,
          formatter: (value) => (input.comparisonVisible ? chartPercent(value) : quoteMoney(value, 0)),
        },
        splitLine: { lineStyle: { color: colors.grid, type: 'dashed' } },
      },
      ...(input.holdingsVisible
        ? [
            {
              type: 'value' as const,
              position: 'right' as const,
              name: 'Stück',
              splitNumber: 4,
              nameTextStyle: { color: colors.real },
              axisLabel: { color: colors.real, formatter: (value: number) => compactHoldings.format(value) },
              splitLine: { show: false },
            },
          ]
        : []),
      ...(input.volumeVisible
        ? [
            {
              type: 'value' as const,
              position: 'left' as const,
              gridIndex: 1,
              splitNumber: 2,
              splitLine: { show: false },
              axisLabel: { color: colors.label, formatter: (value: number) => compactVolume.format(value) },
            },
          ]
        : []),
    ],
    series,
  }
}
