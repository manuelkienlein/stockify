<script setup lang="ts">
import { createApiClient } from '~/shared/api/http'
import type { PortfolioPreferences } from '~/shared/api/generated/stockify'
import { pagePaths } from '~/shared/utils/page-paths'
import type { EChartsOption } from 'echarts'
import { bookingAmount } from '~/features/portfolio/utils/display'
import { transactionLabels } from '~/shared/domain/portfolio-data'
import { longDate, numberFormat, percent, tone } from '~/shared/utils/format'

const { baseCurrency, money } = usePortfolioCurrency()

const { assets, overview, recentTransactions, positions, totalValue, cash, invested, totalProfit, serverSummary } =
  usePortfolio()
const preferences = shallowRef<PortfolioPreferences>()
const api = createApiClient(useApiBase())
watch(
  serverSummary,
  async (summary, _, onCleanup) => {
    const controller = new AbortController()
    onCleanup(() => controller.abort())
    preferences.value = undefined
    if (!summary) return
    try {
      const prefs = await api('getPortfolioPreferences', { signal: controller.signal })
      if (
        !controller.signal.aborted &&
        prefs.portfolioId === summary.portfolioId &&
        prefs.baseCurrency === summary.currency
      )
        preferences.value = prefs
    } catch {
      // Portfolio values remain available even if the secondary display fails.
    }
  },
  { immediate: true },
)
const secondaryValue = computed(() => {
  const prefs = preferences.value
  if (!prefs?.displayCurrency || prefs.displayCurrency === prefs.baseCurrency || totalValue.value === null) return ''
  if (!prefs.exchangeRate || !prefs.rateDate)
    return `Kein Wechselkurs für ${prefs.baseCurrency}/${prefs.displayCurrency}`
  const value = money(totalValue.value * Number(prefs.exchangeRate), undefined, prefs.displayCurrency)
  return `≈ ${value} · Wechselkurs vom ${longDate(prefs.rateDate)}`
})
const rateOfReturn = computed(() =>
  invested.value && invested.value > 0 && totalProfit.value !== null
    ? (totalProfit.value / invested.value) * 100
    : null,
)
const cashWeight = computed(() =>
  totalValue.value && totalValue.value > 0 && cash.value !== null ? (cash.value / totalValue.value) * 100 : null,
)
const valuationCaption = computed(() =>
  serverSummary.value
    ? `${serverSummary.value.valuationComplete ? 'Bewertet am' : 'Unvollständig am'} ${longDate(serverSummary.value.asOf)}`
    : 'Bewertung wird geladen',
)

const metrics = computed(() => [
  {
    label: 'Depotwert',
    value: money(totalValue.value),
    caption: secondaryValue.value ? valuationCaption.value + ' · ' + secondaryValue.value : valuationCaption.value,
    icon: 'i-lucide-wallet',
    color: 'violet',
  },
  {
    label: 'Ertrag seit Beginn',
    value: signedMoney(totalProfit.value),
    caption: `Netto eingezahlt ${money(invested.value)}${rateOfReturn.value === null ? '' : ' · ' + percent(rateOfReturn.value, 2, true)}`,
    icon: 'i-lucide-trending-up',
    color: 'green',
    tone: tone(totalProfit.value),
  },
  {
    label: 'Verrechnungskonto',
    value: money(cash.value),
    caption: cashWeight.value === null ? 'Gebuchter Saldo' : `${percent(cashWeight.value, 1)} des Depotwerts`,
    icon: 'i-lucide-banknote',
    color: 'orange',
    tone: cash.value !== null && cash.value < 0 ? 'text-negative' : undefined,
  },
])

const classNames: Record<string, string> = { Aktie: 'Aktien', ETF: 'Aktien-ETFs', 'Anleihen-ETF': 'Anleihen-ETFs' }
const classColors: Record<string, string> = {
  'Aktien-ETFs': '#6549ee',
  Aktien: '#46b3a2',
  Verrechnungskonto: '#ad9bf9',
  'Anleihen-ETFs': '#f4a864',
}
const fallbackColors = ['#4e83ec', '#e58393', '#df9b48', '#6581a4']

const allocation = computed(() => {
  if (totalValue.value === null) return []
  const groups = new Map<string, number>()
  for (const position of positions.value) {
    if (position.value === null || position.value <= 0) continue
    const category = classNames[position.asset.category] ?? position.asset.category
    groups.set(category, (groups.get(category) ?? 0) + position.value)
  }
  if (cash.value !== null && cash.value > 0) groups.set('Verrechnungskonto', cash.value)

  const total = [...groups.values()].reduce((sum, value) => sum + value, 0)
  return [...groups.entries()]
    .sort((a, b) => b[1] - a[1])
    .map(([name, value], index) => ({
      name,
      value,
      share: (value / total) * 100,
      color: classColors[name] ?? fallbackColors[index % fallbackColors.length],
    }))
})

const allocationOption = computed<EChartsOption>(() => ({
  animationDuration: 350,
  tooltip: { trigger: 'item', confine: true, formatter: '{b}: {d} %' },
  series: [
    {
      type: 'pie',
      radius: ['69%', '93%'],
      center: ['50%', '50%'],
      startAngle: 90,
      label: { show: false },
      labelLine: { show: false },
      data: allocation.value.map((item) => ({
        name: item.name,
        value: item.value,
        itemStyle: { color: item.color, borderColor: '#fff', borderWidth: 3, borderRadius: 4 },
      })),
    },
  ],
}))

const leadingPositions = computed(() =>
  [...positions.value].sort((a, b) => (b.value ?? 0) - (a.value ?? 0)).slice(0, 5),
)
const assetById = computed(() => new Map(assets.value.map((asset) => [asset.id, asset])))

function signedMoney(value: number | null) {
  return value !== null && value > 0 ? `+${money(value)}` : money(value)
}
</script>

<template>
  <div class="overview">
    <header class="view-heading overview-heading">
      <div class="min-w-0 max-w-full">
        <h1>Übersicht</h1>
        <p class="view-subtitle">
          {{
            overview?.total
              ? 'Dein Vermögen und die Entwicklung seit der ersten Buchung.'
              : 'Starte mit deiner ersten Buchung.'
          }}
        </p>
      </div>
      <div class="overview-actions">
        <UButton
          :to="pagePaths.importTransactions"
          color="neutral"
          variant="outline"
          icon="i-lucide-upload"
          label="CSV importieren"
        />
        <UButton :to="pagePaths.newTransaction" icon="i-lucide-plus" label="Neue Transaktion" />
      </div>
    </header>

    <section v-if="overview?.total === 0" class="surface p-6">
      <h2>Dein Depot ist noch leer</h2>
      <p class="mt-2 text-muted">
        Importiere einen Trade-Republic-Export oder eine Stockify-CSV. Vor dem Buchen siehst du die Vorschau. Alternativ
        kannst du eine Einzahlung manuell erfassen.
      </p>
      <details class="mt-4">
        <summary class="cursor-pointer font-medium text-primary">Beispiel ohne Buchung ansehen</summary>
        <p class="mt-2">
          Nach {{ money(1250) }} Einzahlung und einem Kauf von zwei Aktien für je {{ money(209.25) }} mit
          {{ money(1) }} Gebühr verbleiben {{ money(830.5) }} auf dem Verrechnungskonto. Eine Dividende von
          {{ money(0.46) }} erhöht den Saldo auf {{ money(830.96) }}.
        </p>
        <p class="mt-2 text-muted">
          Die <a href="/demo-transaktionen.csv" class="underline" download>Beispiel-CSV</a> setzt Apple (US0378331005)
          im Katalog voraus. Fehlt das Wertpapier, bitte die Verwaltung um Ergänzung.
        </p>
      </details>
    </section>
    <template v-else>
      <section class="overview-metrics" aria-label="Portfolio-Kennzahlen">
        <div v-for="metric in metrics" :key="metric.label" class="surface metric-card">
          <div class="metric-head">
            <span>{{ metric.label }}</span>
            <span :class="['metric-icon', `metric-icon--${metric.color}`]" aria-hidden="true"
              ><UIcon :name="metric.icon"
            /></span>
          </div>
          <div :class="['metric-value', metric.tone]">{{ metric.value }}</div>
          <div class="metric-caption">{{ metric.caption }}</div>
        </div>
      </section>

      <UAlert
        v-if="serverSummary && !serverSummary.valuationComplete"
        color="warning"
        variant="subtle"
        icon="i-lucide-triangle-alert"
        title="Depotbewertung unvollständig"
        description="Für mindestens eine Position fehlen Kurse oder Buchungen aus der Kaufhistorie."
      />
      <PortfolioValuationWarning v-if="serverSummary" :summary="serverSummary" />
      <div class="overview-charts">
        <PortfolioHistoryPanel compact />

        <section class="surface allocation-card" aria-labelledby="allocation-title">
          <div class="chart-heading">
            <div>
              <h2 id="allocation-title">Allokation</h2>
              <p>Nach Anlageform</p>
            </div>
            <UIcon name="i-lucide-chart-pie" class="allocation-icon" aria-hidden="true" />
          </div>
          <template v-if="allocation.length">
            <div class="donut">
              <EChart
                :option="allocationOption"
                :height="174"
                label="Ringdiagramm zur Verteilung des Vermögens nach Anlageformen"
              />
              <div class="donut-caption" aria-hidden="true">
                <strong>{{ allocation.length }}</strong>
                <span>{{ allocation.length === 1 ? 'Anlageform' : 'Anlageformen' }}</span>
              </div>
            </div>
            <ul class="allocation-list">
              <li v-for="item in allocation" :key="item.name">
                <span class="allocation-dot" :style="{ backgroundColor: item.color }" />
                <span>{{ item.name }}</span>
                <strong>{{ percent(item.share, 1) }}</strong>
              </li>
            </ul>
          </template>
          <div v-else class="empty-state chart-empty">
            {{
              totalValue === null && recentTransactions.length
                ? 'Für die Verteilung fehlt eine vollständige Depotbewertung.'
                : 'Die Allokation erscheint, sobald dein Depot einen positiven Bestand oder Guthaben auf dem Verrechnungskonto hat.'
            }}
          </div>
        </section>
      </div>

      <PortfolioPerformanceBreakdown compact />

      <section class="surface positions-card" aria-labelledby="positions-title">
        <header class="chart-heading list-heading">
          <div>
            <h2 id="positions-title">Größte Positionen</h2>
            <p>Nach aktuellem Marktwert</p>
          </div>
          <UButton :to="pagePaths.positions" color="neutral" variant="outline" label="Alle Positionen" />
        </header>
        <ResponsiveTable v-if="leadingPositions.length" class="overview-table-wrap" label="Größte Positionen">
          <table class="data-table row-cards overview-table">
            <thead>
              <tr>
                <th scope="col">Wertpapier</th>
                <th class="table-number" scope="col">Bewertungskurs</th>
                <th class="table-number" scope="col">Stück</th>
                <th class="table-number" scope="col">Marktwert</th>
                <th class="table-number" scope="col">Unrealisiert %</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="position in leadingPositions" :key="position.asset.id">
                <td>
                  <NuxtLink :to="pagePaths.researchInstrument(position.asset.id)" class="asset-link">
                    <span class="asset-mark" :style="{ '--asset-color': position.asset.color }" aria-hidden="true">{{
                      position.asset.initials
                    }}</span>
                    <span class="asset-label"
                      ><strong>{{ position.asset.name }}</strong
                      ><small>{{ position.asset.symbol }}</small></span
                    >
                  </NuxtLink>
                </td>
                <td data-label="Bewertungskurs" class="table-number"><PortfolioQuote :asset="position.asset" /></td>
                <td data-label="Stück" class="table-number">
                  <span v-if="position.basisComplete === false" title="Bekannter Mindestbestand">≥ </span
                  >{{ numberFormat(position.quantity, 4) }}
                </td>
                <td data-label="Marktwert" class="table-number">
                  <strong>{{ money(position.value) }}</strong>
                </td>
                <td data-label="Unrealisiert" class="table-number">
                  <span :class="['return-tag', tone(position.returnPct)]">{{
                    percent(position.returnPct, 2, true)
                  }}</span>
                </td>
              </tr>
            </tbody>
          </table>
        </ResponsiveTable>
        <div v-else class="empty-state chart-empty">Offene Positionen erscheinen nach dem ersten Kauf.</div>
      </section>

      <section class="surface activity-card" aria-labelledby="activity-title">
        <header class="chart-heading list-heading">
          <div>
            <h2 id="activity-title">Letzte Transaktionen</h2>
            <p>Die jüngsten Buchungen im Depot</p>
          </div>
          <UButton :to="pagePaths.transactions" color="neutral" variant="outline" label="Alle Transaktionen" />
        </header>
        <ul v-if="recentTransactions.length" class="activity-list">
          <li v-for="transaction in recentTransactions" :key="transaction.id">
            <span class="metric-icon metric-icon--violet" aria-hidden="true"
              ><UIcon name="i-lucide-receipt-text"
            /></span>
            <span class="activity-description">
              <strong>{{
                transaction.assetId
                  ? (assetById.get(transaction.assetId)?.name ?? transactionLabels[transaction.type])
                  : transactionLabels[transaction.type]
              }}</strong>
              <small>{{ transactionLabels[transaction.type] }} · {{ longDate(transaction.date) }}</small>
            </span>
            <strong>{{ bookingAmount(transaction, baseCurrency) }}</strong>
          </li>
        </ul>
        <div v-else class="empty-state chart-empty">Hier erscheinen deine letzten Buchungen.</div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.overview {
  display: grid;
  gap: 20px;
}
.overview-heading {
  flex-wrap: wrap;
  margin: 0;
}
.overview-actions {
  display: flex;
  flex: 0 0 auto;
  flex-wrap: wrap;
  align-items: center;
  gap: 9px;
}
.overview-metrics {
  display: grid;
  grid-template-columns: minmax(0, 1.18fr) repeat(2, minmax(0, 1fr));
  gap: 16px;
}
.metric-card {
  min-width: 0;
  padding: 16px 17px 17px;
}
.metric-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 7px;
  color: var(--muted, #526077);
  font-size: 0.875rem;
  font-weight: 550;
}
.metric-icon {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  display: inline-grid;
  place-items: center;
  flex: 0 0 auto;
  font-size: 17px;
}
.metric-icon--violet {
  color: #6546ec;
  background: #efebff;
}
.metric-icon--green {
  color: #07805f;
  background: #e5f7ef;
}
.metric-icon--orange {
  color: #a45614;
  background: #fff1e0;
}
.metric-value {
  margin-top: 6px;
  font-size: clamp(1.3rem, 2vw, 1.8rem);
  font-weight: 720;
  letter-spacing: -0.055em;
  line-height: 1.13;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}
.metric-caption {
  margin-top: 8px;
  color: var(--muted, #647088);
  font-size: 0.8125rem;
  line-height: 1.3;
}

.overview-charts {
  display: grid;
  grid-template-columns: minmax(0, 2.12fr) minmax(0, 1fr);
  align-items: stretch;
  gap: 16px;
}
.allocation-card {
  min-width: 0;
  padding: 20px;
}
.chart-heading {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
}
.chart-heading h2 {
  margin: 0;
  font-size: 1.0625rem;
  font-weight: 690;
  letter-spacing: -0.025em;
  line-height: 1.3;
}
.chart-heading p {
  margin: 4px 0 0;
  font-size: 0.875rem;
  line-height: 1.3;
  color: var(--muted, #647088);
}
.chart-empty {
  display: grid;
  min-height: 180px;
  place-content: center;
  padding: 20px;
  text-align: center;
}

.allocation-icon {
  color: #707c99;
  font-size: 19px;
  margin-top: 2px;
}
.donut {
  position: relative;
  margin: 8px 0 6px;
}
.donut-caption {
  position: absolute;
  inset: 0;
  display: flex;
  justify-content: center;
  align-items: center;
  flex-direction: column;
  pointer-events: none;
}
.donut-caption strong {
  font-size: 1.65rem;
  line-height: 1.12;
  font-weight: 730;
  letter-spacing: -0.04em;
}
.donut-caption span {
  color: var(--muted, #647088);
  font-size: 0.8125rem;
}
.allocation-list {
  padding: 0;
  margin: 0;
  list-style: none;
}
.allocation-list li {
  padding: 7px 0;
  display: grid;
  grid-template-columns: 8px 1fr auto;
  align-items: center;
  gap: 9px;
  color: var(--muted, #647088);
  font-size: 0.875rem;
}
.allocation-list li + li {
  border-top: 1px solid var(--line, #e8ebf2);
}
.allocation-list strong {
  color: var(--ink, #141b2d);
  font-size: 0.875rem;
  font-variant-numeric: tabular-nums;
}
.allocation-dot {
  display: block;
  width: 8px;
  height: 8px;
  border-radius: 50%;
}

.positions-card,
.activity-card {
  min-width: 0;
  overflow: hidden;
}
.list-heading {
  align-items: center;
  padding: 18px 20px;
}
.overview-table-wrap {
  overflow: auto;
}
.overview-table {
  width: 100%;
  border-collapse: collapse;
}
.overview-table th,
.overview-table td {
  padding: 11px 20px;
  white-space: nowrap;
  border-top: 1px solid var(--line, #e8ebf2);
}
.overview-table th {
  background: #f8f9fc;
  text-align: left;
  font-size: 0.8125rem;
  color: var(--muted, #647088);
  font-weight: 590;
}
.overview-table td {
  font-size: 0.875rem;
}
.overview-table .table-number {
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.asset-link {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  border-radius: 7px;
}
.asset-link:hover .asset-label strong {
  color: var(--primary, #6347eb);
}
.asset-mark {
  display: inline-grid;
  place-items: center;
  width: 35px;
  height: 35px;
  border-radius: 8px;
  flex: none;
  color: var(--asset-color);
  background: color-mix(in srgb, var(--asset-color) 13%, white);
  font-size: 0.75rem;
  font-weight: 750;
}
.asset-label,
.activity-description {
  min-width: 0;
  overflow-wrap: anywhere;
  display: grid;
  gap: 2px;
}
.asset-label strong,
.activity-description strong {
  font-weight: 620;
}
.asset-label small,
.activity-description small {
  color: var(--muted, #647088);
  font-size: 0.8125rem;
}
.return-tag {
  display: inline-flex;
  border-radius: 6px;
  background: #f2f4f8;
  padding: 3px 6px;
  font-weight: 600;
}
.return-tag.text-positive {
  background: #e8f7ef;
}
.return-tag.text-negative {
  background: #fceef0;
}
.activity-list {
  padding: 0 20px 10px;
  margin: 0;
  list-style: none;
}
.activity-list li {
  display: grid;
  grid-template-columns: 36px 1fr auto;
  gap: 10px;
  align-items: center;
  border-top: 1px solid var(--line, #e8ebf2);
  padding: 10px 0;
  font-size: 0.875rem;
}

@media (max-width: 1170px) {
  .overview-charts {
    grid-template-columns: minmax(0, 1.8fr) minmax(0, 1fr);
  }
  .metric-card {
    padding-inline: 14px;
  }
  .chart-heading {
    flex-wrap: wrap;
  }
}
@media (886px <= width <= 1060px) {
  .overview-metrics {
    gap: 10px;
  }
  .metric-card {
    padding: 14px 12px;
  }
  .metric-head {
    font-size: 0.79rem;
  }
  .metric-value {
    font-size: 1.15rem;
  }
  .metric-icon {
    display: none;
  }
  .metric-caption {
    font-size: 0.76rem;
  }
}
@media (max-width: 885px) {
  .overview-metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 720px) {
  .overview-charts {
    grid-template-columns: minmax(0, 1fr);
  }
  .overview-heading {
    gap: 13px;
  }
  .overview {
    gap: 15px;
  }
  .overview-metrics,
  .overview-charts {
    gap: 11px;
  }
  .metric-value {
    font-size: clamp(1.16rem, 4.5vw, 1.65rem);
  }
  .metric-card {
    padding: 11px;
  }
  .metric-icon {
    width: 29px;
    height: 29px;
    border-radius: 7px;
    font-size: 15px;
  }
  .allocation-card,
  .list-heading {
    padding: 14px;
  }
  .activity-list {
    padding-inline: 14px;
  }
  .activity-list li {
    grid-template-columns: 29px 1fr auto;
  }
}
@media (max-width: 400px) {
  .metric-head {
    font-size: 0.8125rem;
  }
  .metric-caption {
    font-size: 0.75rem;
  }
  .metric-head .metric-icon {
    width: 23px;
    height: 23px;
    font-size: 13px;
  }
}

.metric-card:first-child {
  background: linear-gradient(115deg, #f3f1ff, #fff 90%);
  border-color: #d9d3fc;
}
.metric-card:first-child .metric-value {
  font-size: clamp(1.7rem, 2.4vw, 2.15rem);
  letter-spacing: -0.04em;
}
@media (max-width: 885px) {
  .metric-card:first-child {
    grid-column: 1/-1;
  }
}
@media (max-width: 520px) {
  .overview-actions {
    display: grid;
    width: 100%;
  }
  .overview-actions :deep(a) {
    justify-content: center;
  }
  .overview-metrics {
    grid-template-columns: minmax(0, 1fr);
  }
  .activity-list li {
    grid-template-columns: minmax(0, 1fr) auto;
  }
  .activity-list .metric-icon {
    display: none;
  }
  .activity-list li > strong {
    max-width: 42vw;
    text-align: right;
    overflow-wrap: anywhere;
  }
}
</style>
