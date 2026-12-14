<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { longDate, numberFormat, percent, tone } from '~/shared/utils/format'
import type { ApiAnnualReport } from '~/features/portfolio/api/portfolio-api-model'

const props = defineProps<{ report: ApiAnnualReport }>()
const { assets } = usePortfolio()
const assetById = computed(() => new Map(assets.value.map((asset) => [asset.id, asset])))
const rankBy = ref<'profit' | 'return'>('profit')

const trades = computed(() =>
  props.report.realizedTrades.flatMap((trade) => {
    const asset = assetById.value.get(trade.instrumentId)
    if (!asset) return []
    const cost = Number(trade.cost)
    const profit = Number(trade.profit)
    return [
      { ...trade, asset, profit, quantity: Number(trade.quantity), returnPct: cost > 0 ? (profit / cost) * 100 : null },
    ]
  }),
)

const winners = computed(() => trades.value.filter((trade) => trade.profit >= 0.005))
const losers = computed(() => trades.value.filter((trade) => trade.profit <= -0.005))
const neutral = computed(() => trades.value.length - winners.value.length - losers.value.length)
const sum = (items: typeof trades.value) => items.reduce((total, item) => total + item.profit, 0)
const realized = computed(() => Number(props.report.totals.realizedProfit))
const average = (items: typeof trades.value) => (items.length ? sum(items) / items.length : null)

function ranked(items: typeof trades.value, direction: 1 | -1) {
  const byReturn = rankBy.value === 'return'
  return items
    .filter((item) => !byReturn || item.returnPct !== null)
    .sort((a, b) => {
      const left = byReturn ? a.returnPct! : a.profit
      const right = byReturn ? b.returnPct! : b.profit
      return direction * (left - right) || b.date.localeCompare(a.date)
    })
    .slice(0, 5)
}

const ranking = computed(() => [
  {
    id: 'best',
    title: 'Beste Trades',
    icon: 'i-lucide-trending-up',
    items: ranked(winners.value, -1),
    empty: 'Keine Gewinntrades für diese Rangliste.',
  },
  {
    id: 'worst',
    title: 'Schlechteste Trades',
    icon: 'i-lucide-trending-down',
    items: ranked(losers.value, 1),
    empty: 'Keine Verlusttrades für diese Rangliste.',
  },
])

const signedEuros = new Intl.NumberFormat('de-DE', { style: 'currency', currency: 'EUR', signDisplay: 'exceptZero' })
function euroResult(value: number | null) {
  return value === null ? '–' : signedEuros.format(Math.abs(value) < 0.005 ? 0 : value)
}

function tradeResult(trade: (typeof trades.value)[number]) {
  return rankBy.value === 'return' && trade.returnPct !== null
    ? percent(trade.returnPct, 2, true)
    : euroResult(trade.profit)
}

function tradeComparison(trade: (typeof trades.value)[number]) {
  if (rankBy.value === 'return') return euroResult(trade.profit)
  return trade.returnPct === null ? '–' : percent(trade.returnPct, 2, true)
}

const insights = computed(() => [
  {
    label: 'Realisiertes Ergebnis',
    value: euroResult(realized.value),
    detail: props.report.realizedProfitComplete ? 'Handelsergebnis vor Steuern' : 'Belegter Anteil vor Steuern',
    tone: tone(realized.value),
  },
  {
    label: 'Gewinnquote',
    value: trades.value.length ? percent((winners.value.length / trades.value.length) * 100, 1) : '–',
    detail: `${winners.value.length} von ${trades.value.length} Abschlüssen mit Gewinn`,
  },
  {
    label: 'Ø Gewinntrade',
    value: euroResult(average(winners.value)),
    detail: `${winners.value.length} mit Gewinn`,
    tone: 'text-positive',
  },
  {
    label: 'Ø Verlusttrade',
    value: euroResult(average(losers.value)),
    detail: `${losers.value.length} mit Verlust`,
    tone: 'text-negative',
  },
])
</script>

<template>
  <section class="surface trade-report" aria-labelledby="annual-trade-title">
    <header class="surface-heading trade-report-heading">
      <div>
        <h2 id="annual-trade-title">Abgeschlossene Trades</h2>
        <p>{{ report.year }} · FIFO-Ergebnis inklusive Handelsgebühren, vor Steuern</p>
      </div>
      <div
        v-if="trades.length"
        class="choice-bar trade-ranking-controls"
        role="group"
        aria-label="Trade-Rangliste sortieren"
      >
        <button type="button" :aria-pressed="rankBy === 'profit'" @click="rankBy = 'profit'">Ergebnis in €</button>
        <button type="button" :aria-pressed="rankBy === 'return'" @click="rankBy = 'return'">Rendite in %</button>
      </div>
    </header>

    <template v-if="trades.length">
      <dl class="trade-insights" aria-label="Handelskennzahlen des Jahres">
        <div v-for="item in insights" :key="item.label" class="trade-insight">
          <dt>{{ item.label }}</dt>
          <dd class="trade-insight-value" :class="item.value === '–' ? undefined : item.tone">{{ item.value }}</dd>
          <dd class="trade-insight-detail">{{ item.detail }}</dd>
        </div>
      </dl>

      <div class="trade-rankings">
        <section
          v-for="group in ranking"
          :key="group.id"
          class="trade-ranking"
          :data-tone="group.id"
          :aria-labelledby="`annual-trade-${group.id}`"
        >
          <h3 :id="`annual-trade-${group.id}`"><UIcon :name="group.icon" />{{ group.title }}</h3>
          <ol v-if="group.items.length">
            <li v-for="trade in group.items" :key="trade.transactionId" class="trade-entry">
              <NuxtLink class="trade-link" :to="pagePaths.researchInstrument(trade.asset.id)">
                <span class="symbol-tile" :style="{ '--asset-color': trade.asset.color }" aria-hidden="true">{{
                  trade.asset.initials
                }}</span>
                <span class="trade-asset"
                  ><strong>{{ trade.asset.name }}</strong
                  ><small>{{ trade.asset.symbol }} · {{ longDate(trade.date) }}</small></span
                >
              </NuxtLink>
              <div class="trade-quantity">
                <strong>{{ numberFormat(trade.quantity, Number.isInteger(trade.quantity) ? 0 : 4) }} Stk.</strong>
                <small>Verkauf</small>
              </div>
              <div class="trade-result" :class="tone(trade.profit)">
                <strong>{{ tradeResult(trade) }}</strong>
                <small>{{ tradeComparison(trade) }}</small>
              </div>
            </li>
          </ol>
          <p v-else class="trade-rank-empty">{{ group.empty }}</p>
        </section>
      </div>
      <p class="trade-note">
        Die Ranglisten zeigen bis zu fünf Abschlüsse je Seite. Die Rendite bezieht sich auf die dem Abschluss
        zugeordneten Kosten.
        <span v-if="neutral">Ergebnisneutrale Abschlüsse zählen nur im Nenner der Gewinnquote ({{ neutral }}).</span>
      </p>
    </template>

    <p v-else class="empty-state trade-report-empty">
      Für {{ report.year }} sind keine abgeschlossenen Trades mit realisiertem Ergebnis erfasst.
    </p>
  </section>
</template>

<style scoped>
.trade-report {
  padding: 18px 19px;
  min-width: 0;
}
.trade-report-heading {
  margin-bottom: 15px;
  flex-wrap: wrap;
  align-items: center;
}
.trade-insights {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 1px;
  border: 1px solid var(--line);
  border-radius: 9px;
  background: var(--line);
  overflow: hidden;
}
.trade-insight {
  display: grid;
  align-content: start;
  gap: 3px;
  padding: 12px 13px;
  background: #f9faff;
}
.trade-insight dt {
  color: var(--muted);
  font-size: 0.79rem;
  font-weight: 580;
}
.trade-insight-value {
  font-size: clamp(17px, 2vw, 23px);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.04em;
}
.trade-insight-detail,
.trade-entry small {
  display: block;
  color: var(--muted);
  font-size: 0.74rem;
}
.trade-rankings {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 13px;
  margin-top: 15px;
}
.trade-ranking {
  --trade-tint: #eaf7f1;
  --trade-ink: var(--positive);
  border: 1px solid var(--line);
  border-radius: 9px;
  min-width: 0;
  overflow: hidden;
}
.trade-ranking[data-tone='worst'] {
  --trade-tint: #fbf0f3;
  --trade-ink: var(--negative);
}
.trade-ranking h3 {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 10px 12px;
  color: var(--trade-ink);
  background: var(--trade-tint);
  font-size: 0.83rem;
  font-weight: 700;
}
.trade-ranking h3 .iconify {
  font-size: 15px;
}
.trade-entry {
  display: grid;
  grid-template-columns: minmax(0, 1fr) repeat(2, auto);
  align-items: center;
  gap: 10px;
  padding: 10px 11px;
}
.trade-entry + .trade-entry {
  border-top: 1px solid var(--line);
}
.trade-entry strong {
  font-size: 0.82rem;
  font-weight: 640;
}
.trade-link {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: 7px;
}
.trade-link:hover strong {
  color: var(--primary);
}
.trade-link .symbol-tile {
  width: 30px;
  height: 30px;
}
.trade-asset {
  min-width: 0;
}
.trade-asset strong {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.trade-quantity {
  color: var(--ink);
  text-align: right;
  white-space: nowrap;
}
.trade-result {
  text-align: right;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.trade-rank-empty {
  padding: 17px 12px;
  color: var(--muted);
  font-size: 0.83rem;
}
.trade-report-empty {
  padding: 26px 15px;
}
.trade-note {
  margin-top: 12px;
  color: var(--muted);
  font-size: 0.77rem;
}
@media (max-width: 980px) {
  .trade-rankings {
    grid-template-columns: minmax(0, 1fr);
  }
}
@media (max-width: 610px) {
  .trade-insights {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 420px) {
  .trade-report {
    padding: 14px;
  }
  .trade-entry {
    gap: 6px;
    padding-inline: 8px;
  }
  .trade-link .symbol-tile {
    display: none;
  }
}
@media print {
  .trade-ranking-controls {
    display: none;
  }
  .trade-ranking {
    break-inside: avoid;
  }
}
</style>
