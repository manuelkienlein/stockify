<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import type { EChartsOption } from 'echarts'
import { longDate, numberFormat, tone } from '~/shared/utils/format'
import { decimalNumber } from '~/features/portfolio/api/portfolio-api-model'
import { simulateTaxScenario } from '~/features/tax/utils/tax-scenario'
import { transactionNumber } from '~/features/transactions/utils/transaction-csv'

const { baseCurrency, money } = usePortfolioCurrency()

useSeoMeta({ title: 'Steuern | Stockify' })

const { assets, overview, investmentPerformance, serverSummary } = usePortfolio()
const today = new Date().toLocaleDateString('sv-SE')
const showScenario = ref(false)
const year = ref(today.slice(0, 4))
const {
  transactions,
  status: ledgerStatus,
  reload: reloadLedger,
} = useLedgerEntries(() => ({
  from: year.value + '-01-01',
  to: year.value + '-12-31',
}))
const bookedTransactions = computed(() =>
  transactions.value.filter((row) => row.date <= (serverSummary.value?.asOf ?? today)),
)
const assetById = computed(() => new Map(assets.value.map((asset) => [asset.id, asset])))
const { report, status: reportStatus, reload } = useAnnualPortfolioReport(() => Number(year.value))
const assetFilter = ref('all')
const sourceFilter = ref('all')
const years = computed(() =>
  [...new Set([today.slice(0, 4), ...(overview.value?.years ?? []).map(String).filter((y) => y <= today.slice(0, 4))])]
    .sort()
    .reverse(),
)
watch(
  years,
  (values) => {
    if (!values.includes(year.value)) year.value = values[0]!
  },
  { immediate: true },
)
const yearTaxes = computed(() =>
  bookedTransactions.value.filter(
    (row) => (row.type === 'tax' || row.type === 'taxRefund') && row.date.startsWith(year.value),
  ),
)
const taxAssetOptions = computed(() => [
  { value: 'all', label: 'Alle Wertpapiere' },
  ...[...new Set(yearTaxes.value.map((row) => row.assetId ?? 'unassigned'))].map((id) => ({
    value: id,
    label: id === 'unassigned' ? 'Ohne Zuordnung' : (assetById.value.get(id)?.name ?? id),
  })),
])
const taxSourceOptions = [
  { value: 'all', label: 'Alle Buchungsquellen' },
  ...['Manuell', 'CSV'].map((source) => ({ label: source, value: source })),
]
const taxRows = computed(() =>
  yearTaxes.value
    .filter(
      (row) =>
        (assetFilter.value === 'all' || (row.assetId ?? 'unassigned') === assetFilter.value) &&
        (sourceFilter.value === 'all' || row.source === sourceFilter.value),
    )
    .sort((a, b) => b.date.localeCompare(a.date)),
)

watch(year, () => {
  assetFilter.value = 'all'
  sourceFilter.value = 'all'
})
watch(taxAssetOptions, (options) => {
  if (!options.some((option) => option.value === assetFilter.value)) assetFilter.value = 'all'
})

function taxImpact(row: (typeof yearTaxes.value)[number]) {
  return row.type === 'taxRefund' ? -row.amount : row.amount
}

const paid = computed(() => decimalNumber(report.value?.totals.taxPaid ?? null))
const refunds = computed(() => decimalNumber(report.value?.totals.taxRefunded ?? null))
const netTaxes = computed(() => (paid.value === null || refunds.value === null ? null : paid.value - refunds.value))
const visiblePaid = computed(() => taxRows.value.reduce((sum, row) => sum + taxImpact(row), 0))
const incompleteBasis = computed(() => report.value?.realizedProfitComplete === false)
const unrealized = computed(() => decimalNumber(serverSummary.value?.unrealizedProfit ?? null))
const realized = computed(() => decimalNumber(report.value?.totals.realizedProfit ?? null))
const dividends = computed(() => decimalNumber(report.value?.totals.dividends ?? null))

const summaries = computed(() => [
  {
    icon: 'i-lucide-landmark',
    label: 'Steuern netto',
    value: netTaxes.value,
    hint: `${money(paid.value)} Abzüge · ${money(refunds.value)} Erstattungen`,
    accent: 'teal',
  },
  {
    icon: 'i-lucide-circle-check-big',
    label: 'Realisiertes Handelsergebnis',
    value: realized.value,
    hint: incompleteBasis.value
      ? 'Belegter Anteil · Historie unvollständig'
      : `${year.value} · inkl. Handelsgebühren, vor Steuern`,
    accent: 'purple',
    signed: true,
  },
  {
    icon: 'i-lucide-chart-no-axes-combined',
    label: 'Unrealisiertes Ergebnis',
    value: unrealized.value,
    hint: serverSummary.value ? 'Offene Positionen am ' + longDate(serverSummary.value.asOf) : 'Aktueller Bestand',
    accent: 'blue',
    signed: true,
  },
  {
    icon: 'i-lucide-banknote',
    label: 'Gebuchte Dividenden',
    value: dividends.value,
    hint: `${year.value} · laut Transaktionsbuch`,
    accent: 'orange',
  },
])

const months = ['Jan', 'Feb', 'Mär', 'Apr', 'Mai', 'Jun', 'Jul', 'Aug', 'Sep', 'Okt', 'Nov', 'Dez']
const monthlyTaxes = computed(() =>
  (report.value?.months ?? []).map((month) => Number(month.totals.taxPaid) - Number(month.totals.taxRefunded)),
)
const taxChart = computed<EChartsOption>(() => ({
  animationDuration: 240,
  grid: { top: 16, bottom: 32, left: 67, right: 12 },
  tooltip: {
    confine: true,
    trigger: 'axis',
    valueFormatter: (value) => (typeof value === 'number' ? money(value) : '–'),
  },
  xAxis: {
    type: 'category',
    data: months,
    axisTick: { show: false },
    axisLine: { lineStyle: { color: '#e6e9f1' } },
    axisLabel: { color: '#627087', hideOverlap: true },
  },
  yAxis: {
    type: 'value',
    axisLabel: { color: '#627087', formatter: (value) => money(value, 0) },
    splitLine: { lineStyle: { color: '#edf0f5', type: 'dashed' } },
  },
  series: [
    {
      name: 'Steuern netto',
      type: 'bar',
      data: monthlyTaxes.value.map((value) => ({ value, itemStyle: { color: value < 0 ? '#158765' : '#7155ef' } })),
      barMaxWidth: 29,
    },
  ],
}))

const taxNotes = computed(() => {
  const labels = new Map([
    ['quellensteuer', 'Quellensteuer'],
    ['kapitalertragsteuer', 'Kapitalertragsteuer'],
    ['solidaritätszuschlag', 'Solidaritätszuschlag'],
    ['kirchensteuer', 'Kirchensteuer'],
  ])
  const totals = new Map<string, number>()
  for (const row of yearTaxes.value) {
    const label =
      row.type === 'taxRefund'
        ? 'Steuererstattungen'
        : (labels.get(row.note?.trim().toLowerCase() ?? '') ?? 'Ohne ausgewiesene Steuerart')
    totals.set(label, (totals.get(label) ?? 0) + taxImpact(row))
  }
  return [...totals].map(([label, amount]) => ({ label, amount })).sort((a, b) => b.amount - a.amount)
})

const candidates = computed(() =>
  assets.value
    .flatMap((asset) => {
      const performance = investmentPerformance.value.get(asset.id)
      return asset.category === 'Aktie' &&
        asset.valuationKind &&
        asset.priceCurrency === baseCurrency.value &&
        asset.price > 0 &&
        performance &&
        performance.basisComplete !== false &&
        performance.quantity > 0 &&
        performance.openLots.length
        ? [{ asset, performance }]
        : []
    })
    .sort((a, b) => (a.performance.unrealized ?? 0) - (b.performance.unrealized ?? 0)),
)
const scenarioAssetId = ref('')
const selected = computed(() => candidates.value.find((item) => item.asset.id === scenarioAssetId.value))
const fields = reactive({
  quantity: '',
  sellPrice: '',
  buyPrice: '',
  sellFee: '1',
  buyFee: '1',
  eligibleGains: '0',
  rate: '26,375',
})

watch(
  candidates,
  (list) => {
    if (!list.some((item) => item.asset.id === scenarioAssetId.value)) scenarioAssetId.value = list[0]?.asset.id ?? ''
  },
  { immediate: true },
)

watch(
  scenarioAssetId,
  () => {
    const candidate = selected.value
    if (!candidate) return
    fields.quantity = String(candidate.performance.quantity).replace('.', ',')
    fields.sellPrice = String(candidate.asset.price).replace('.', ',')
    fields.buyPrice = fields.sellPrice
  },
  { immediate: true },
)

const stockSales = computed(() =>
  (report.value?.realizedTrades ?? []).filter((item) => assetById.value.get(item.instrumentId)?.category === 'Aktie'),
)
const stockGains = computed(() =>
  report.value ? stockSales.value.reduce((sum, item) => sum + Math.max(0, Number(item.profit)), 0) : null,
)
const stockLosses = computed(() =>
  report.value ? stockSales.value.reduce((sum, item) => sum + Math.max(0, -Number(item.profit)), 0) : null,
)

const scenario = computed(() =>
  selected.value
    ? simulateTaxScenario(
        {
          quantity: transactionNumber(fields.quantity) ?? NaN,
          sellPrice: transactionNumber(fields.sellPrice) ?? NaN,
          buyPrice: transactionNumber(fields.buyPrice) ?? NaN,
          sellFee: transactionNumber(fields.sellFee) ?? NaN,
          buyFee: transactionNumber(fields.buyFee) ?? NaN,
          eligibleGains: transactionNumber(fields.eligibleGains) ?? NaN,
          rate: transactionNumber(fields.rate) ?? NaN,
        },
        selected.value.performance.openLots,
      )
    : null,
)

function signedMoney(value: number | null) {
  if (value === null) return '–'
  return value >= 0.005 ? `+${money(value)}` : money(Math.abs(value) < 0.005 ? 0 : value)
}
</script>

<template>
  <div class="tax-page">
    <header class="view-heading">
      <div>
        <h1>Steuern</h1>
        <p class="view-subtitle">
          Gebuchte Steuerabgänge, Handelsergebnis und eine Szenariorechnung für Aktienverkäufe.
        </p>
      </div>
      <UFormField label="Buchungsjahr" name="tax-year">
        <USelect v-model="year" :items="years" size="lg" />
      </UFormField>
    </header>

    <UAlert v-if="ledgerStatus === 'error'" color="error" title="Steuerbuchungen konnten nicht geladen werden">
      <template #actions><UButton size="sm" label="Erneut laden" @click="reloadLedger" /></template>
    </UAlert>
    <UAlert
      v-if="reportStatus === 'error'"
      class="mb-4"
      color="error"
      variant="subtle"
      title="Steuerbeträge konnten nicht geladen werden"
    >
      <template #actions
        ><UButton size="sm" color="neutral" variant="outline" @click="reload">Erneut laden</UButton></template
      >
    </UAlert>
    <div class="choice-bar flex-wrap justify-self-start" role="group" aria-label="Steueransicht">
      <button :aria-pressed="!showScenario" @click="showScenario = false">Gebuchte Steuern</button>
      <button :aria-pressed="showScenario" @click="showScenario = true">Szenario berechnen</button>
    </div>
    <template v-if="!showScenario">
      <div class="tax-grid-metrics" :aria-busy="reportStatus === 'loading'">
        <article v-for="item in summaries" :key="item.label" class="surface tax-metric">
          <span class="tax-icon" :data-accent="item.accent"><UIcon :name="item.icon" /></span>
          <span class="tax-metric-label">{{ item.label }}</span>
          <strong :class="item.signed ? tone(item.value) : ''">{{
            item.signed ? signedMoney(item.value) : money(item.value)
          }}</strong>
          <small>{{ item.hint }}</small>
        </article>
      </div>

      <p v-if="ledgerStatus === 'loading'" class="empty-state" role="status">Steuerbuchungen werden geladen …</p>
      <div v-if="ledgerStatus === 'ready'" class="tax-split">
        <section class="surface tax-card" aria-labelledby="tax-chart-heading">
          <div class="surface-heading tax-heading">
            <div>
              <h2 id="tax-chart-heading">Steuern pro Monat</h2>
              <p>Abzüge abzüglich Erstattungen im Kalenderjahr {{ year }}</p>
            </div>
          </div>
          <EChart
            v-if="report && yearTaxes.length"
            :option="taxChart"
            :height="225"
            :label="`Balkendiagramm der Nettosteuern im Jahr ${year}`"
          />
          <p v-else-if="reportStatus === 'loading'" class="empty-state" role="status">
            Die Monatswerte werden geladen …
          </p>
          <p v-else-if="report" class="empty-state">Für dieses Jahr sind keine Steuerbuchungen erfasst.</p>
        </section>

        <section class="surface tax-card" aria-labelledby="tax-note-heading">
          <div class="surface-heading tax-heading">
            <div>
              <h2 id="tax-note-heading">Steuern nach Buchungsart</h2>
              <p>Steuerart laut Buchungsnotiz, soweit angegeben.</p>
            </div>
          </div>
          <dl v-if="taxNotes.length" class="tax-list">
            <div v-for="item in taxNotes" :key="item.label">
              <dt>{{ item.label }}</dt>
              <dd>{{ money(item.amount) }}</dd>
            </div>
            <div class="tax-list-total">
              <dt>Netto {{ year }}</dt>
              <dd>{{ money(netTaxes) }}</dd>
            </div>
          </dl>
          <p v-else class="empty-state">Für {{ year }} sind keine Steuerarten ausgewiesen.</p>
        </section>
      </div>

      <section
        v-if="ledgerStatus === 'ready'"
        class="surface tax-card tax-booking-card"
        aria-labelledby="tax-booking-heading"
      >
        <div class="surface-heading tax-table-heading">
          <div>
            <h2 id="tax-booking-heading">Steuerbuchungen</h2>
            <p>{{ taxRows.length }} Buchungen · {{ money(visiblePaid) }} netto</p>
          </div>
          <div class="tax-filters">
            <USelect v-model="assetFilter" aria-label="Wertpapier filtern" :items="taxAssetOptions" />
            <USelect v-model="sourceFilter" aria-label="Buchungsquelle filtern" :items="taxSourceOptions" />
          </div>
        </div>
        <p v-if="!taxRows.length" class="empty-state">Keine passenden Steuerbuchungen.</p>
        <div v-else class="tax-table-scroll">
          <table class="data-table">
            <thead>
              <tr>
                <th scope="col">Datum</th>
                <th scope="col">Wertpapier</th>
                <th scope="col">Buchungsnotiz</th>
                <th scope="col">Quelle</th>
                <th scope="col" class="numeric">Steuerbetrag</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in taxRows" :key="row.id">
                <td>{{ longDate(row.date) }}</td>
                <td>
                  <NuxtLink
                    v-if="row.assetId && assetById.has(row.assetId)"
                    :to="pagePaths.researchInstrument(row.assetId)"
                    >{{ assetById.get(row.assetId)?.name }}</NuxtLink
                  ><span v-else>Ohne Zuordnung</span>
                </td>
                <td>{{ row.type === 'taxRefund' ? 'Steuererstattung' : row.note || '–' }}</td>
                <td>
                  <span class="tax-source">{{ row.source }}</span>
                </td>
                <td class="numeric tax-amount">{{ money(taxImpact(row)) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>
    <section v-else class="surface tax-card tax-scenario" aria-labelledby="tax-scenario-heading">
      <div class="surface-heading tax-heading">
        <div>
          <h2 id="tax-scenario-heading">Verlustverkauf und Rückkauf</h2>
          <p>
            Modellrechnung mit dem Bestand vom
            {{ serverSummary ? longDate(serverSummary.asOf) : 'aktuellen Stichtag' }}. Dein Depot bleibt unverändert.
          </p>
        </div>
        <span class="tag">Simulation · Deutschland</span>
      </div>

      <div v-if="candidates.length" class="scenario-content">
        <div class="scenario-inputs">
          <UFormField class="tax-wide" label="Gehaltene Einzelaktie" name="scenario-stock">
            <USelect
              v-model="scenarioAssetId"
              :items="
                candidates.map((item) => ({ label: `${item.asset.name} (${item.asset.symbol})`, value: item.asset.id }))
              "
              class="w-full"
            />
          </UFormField>
          <p v-if="selected" class="scenario-stock-note tax-wide">
            {{ numberFormat(selected.performance.quantity, 4) }} Stück offen ·
            {{ selected.asset.valuationKind === 'MARKET' ? 'Marktkurs' : 'Buchungskurs' }}
            {{ money(selected.asset.price)
            }}<template v-if="selected.asset.priceDate"> vom {{ longDate(selected.asset.priceDate) }}</template>
          </p>
          <UFormField label="Stückzahl" name="scenario-quantity"
            ><UInput v-model="fields.quantity" inputmode="decimal" class="w-full"
          /></UFormField>
          <UFormField label="Steuersatz im Modell (%)" name="scenario-rate"
            ><UInput v-model="fields.rate" inputmode="decimal" class="w-full"
          /></UFormField>
          <UFormField :label="`Verkaufskurs (${baseCurrency})`" name="scenario-sell"
            ><UInput v-model="fields.sellPrice" inputmode="decimal" class="w-full"
          /></UFormField>
          <UFormField :label="`Rückkaufkurs (${baseCurrency})`" name="scenario-buy"
            ><UInput v-model="fields.buyPrice" inputmode="decimal" class="w-full"
          /></UFormField>
          <UFormField :label="`Verkaufsgebühr (${baseCurrency})`" name="scenario-sell-fee"
            ><UInput v-model="fields.sellFee" inputmode="decimal" class="w-full"
          /></UFormField>
          <UFormField :label="`Rückkaufgebühr (${baseCurrency})`" name="scenario-buy-fee"
            ><UInput v-model="fields.buyFee" inputmode="decimal" class="w-full"
          /></UFormField>
          <UFormField
            class="tax-wide"
            :label="`Noch verrechenbare Aktiengewinne (${baseCurrency})`"
            name="scenario-eligible"
            help="Aus der Brokerabrechnung übernehmen, nach bereits genutzten Verlusten und Freibeträgen."
          >
            <UInput v-model="fields.eligibleGains" inputmode="decimal" class="w-full" />
          </UFormField>
          <p class="scenario-stock-note tax-wide">
            Im Buchungsjahr {{ year }} erfasst: {{ money(stockGains) }} Gewinne und {{ money(stockLosses) }} Verluste
            aus Aktienverkäufen.
          </p>
        </div>

        <div class="scenario-results" aria-live="polite">
          <template v-if="scenario?.result">
            <div class="scenario-score">
              <span>Mögliche rechnerische Steuerentlastung</span>
              <strong>{{ money(scenario.result.taxReduction) }}</strong>
              <p>Bis zur Höhe der manuell eingegebenen verrechenbaren Gewinne.</p>
            </div>
            <dl class="tax-list scenario-list">
              <div>
                <dt>Bisherige Anschaffungskosten (FIFO)</dt>
                <dd>{{ money(scenario.result.historicalCost) }}</dd>
              </div>
              <div>
                <dt>Handelsergebnis beim Verkauf</dt>
                <dd :class="tone(scenario.result.realized)">{{ signedMoney(scenario.result.realized) }}</dd>
              </div>
              <div>
                <dt>Im Modell verrechneter Verlust</dt>
                <dd>{{ money(scenario.result.offset) }}</dd>
              </div>
              <div>
                <dt>Im Modell unverrechneter Verlust</dt>
                <dd>{{ money(scenario.result.unusedLoss) }}</dd>
              </div>
              <div>
                <dt>Gebühren beider Orders</dt>
                <dd>{{ money(scenario.result.turnoverFees) }}</dd>
              </div>
              <div>
                <dt>Kursdifferenz beim Rückkauf</dt>
                <dd>{{ signedMoney(scenario.result.priceDifference) }}</dd>
              </div>
              <div>
                <dt>Liquiditätseffekt der Orders</dt>
                <dd :class="tone(scenario.result.turnoverCashFlow)">
                  {{ signedMoney(scenario.result.turnoverCashFlow) }}
                </dd>
              </div>
              <div v-if="scenario.result.realized <= 0" class="tax-list-total">
                <dt>Liquiditätseffekt inkl. Modell-Entlastung</dt>
                <dd :class="tone(scenario.result.shortTermCashEffect)">
                  {{ signedMoney(scenario.result.shortTermCashEffect) }}
                </dd>
              </div>
              <div>
                <dt>Neue Anschaffungskosten</dt>
                <dd>{{ money(scenario.result.repurchaseCost) }}</dd>
              </div>
              <div>
                <dt>Differenz beim späteren Gewinn*</dt>
                <dd>{{ signedMoney(scenario.result.laterGainDifference) }}</dd>
              </div>
            </dl>
            <p v-if="scenario.result.realized > 0" class="scenario-footnote">
              Der angenommene Verkauf ergibt einen Gewinn. Eine mögliche Steuer darauf ist in dieser Rechnung nicht
              enthalten.
            </p>
            <p class="scenario-footnote">
              * Bei einem späteren Verkauf zum selben Kurs wie ohne den Rückkauf. Eine niedrigere Kostenbasis kann den
              späteren Gewinn erhöhen.
            </p>
          </template>
          <p v-else-if="scenario?.error" class="scenario-error" role="alert">{{ scenario.error }}</p>
        </div>
      </div>
      <p v-else class="empty-state">Die Simulation benötigt eine offene Position in einer Einzelaktie.</p>

      <aside class="scenario-context" aria-label="Annahmen und Rechtsgrundlagen">
        <UIcon name="i-lucide-info" />
        <div>
          <strong>Annahmen der Simulation</strong>
          <p>
            Aktienverluste sind nur mit Gewinnen aus Aktienverkäufen verrechenbar. Das Modell bildet weder
            Broker-Verlusttöpfe noch die persönliche steuerliche Anerkennung eines Rückkaufs ab. Es verändert keine
            Buchungen.
            <a href="https://www.gesetze-im-internet.de/estg/__20.html" target="_blank" rel="noopener noreferrer"
              >§ 20 Abs. 6 EStG</a
            >
            ·
            <a
              href="https://www.bundesfinanzhof.de/de/entscheidung/entscheidungen-online/detail/STRE201710136/"
              target="_blank"
              rel="noopener noreferrer"
              >BFH zur Einzelfallprüfung</a
            >
          </p>
          <p>
            Der Startwert von 26,375 % modelliert 25 % Einkommensteuer auf Kapitalerträge zuzüglich 5,5 %
            Solidaritätszuschlag auf diese Steuer, ohne Kirchensteuer.
            <a href="https://www.gesetze-im-internet.de/estg/__32d.html" target="_blank" rel="noopener noreferrer"
              >§ 32d EStG</a
            >
            ·
            <a href="https://www.gesetze-im-internet.de/solzg_1995/__4.html" target="_blank" rel="noopener noreferrer"
              >§ 4 SolzG</a
            >
          </p>
        </div>
      </aside>
    </section>
  </div>
</template>

<style scoped>
.tax-page {
  min-width: 0;
}
.tax-grid-metrics {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 16px;
}
.tax-metric {
  display: grid;
  align-content: start;
  gap: 8px;
  padding: 17px;
}
.tax-icon {
  display: inline-grid;
  place-items: center;
  width: 34px;
  height: 34px;
  border-radius: 8px;
  background: #ece8ff;
  color: #6045d9;
  font-size: 17px;
}
.tax-icon[data-accent='teal'] {
  background: #e2f5ee;
  color: #137558;
}
.tax-icon[data-accent='blue'] {
  background: #e8f1ff;
  color: #3a67c7;
}
.tax-icon[data-accent='orange'] {
  background: #fff1df;
  color: #a35c14;
}
.tax-metric-label {
  color: var(--muted);
  font-size: 0.83rem;
  font-weight: 600;
}
.tax-metric strong {
  font-variant-numeric: tabular-nums;
  font-size: clamp(1.05rem, 2.1vw, 1.58rem);
  line-height: 1.06;
  font-weight: 725;
  letter-spacing: -0.04em;
}
.tax-metric small {
  color: var(--muted);
  font-size: 0.76rem;
  line-height: 1.4;
}
.tax-card {
  padding: 18px 20px;
  min-width: 0;
}
.tax-split {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(0, 1fr);
  gap: 16px;
  margin-bottom: 16px;
}
.tax-heading {
  align-items: flex-start;
  margin-bottom: 14px;
}
.tax-heading p,
.tax-table-heading p {
  margin-top: 4px;
}
.tax-list {
  margin: 0;
  display: grid;
  gap: 0;
}
.tax-list > div {
  display: grid;
  grid-template-columns: minmax(0, 1fr) max-content;
  gap: 10px;
  align-items: baseline;
  padding: 9px 0;
  border-bottom: 1px solid var(--line);
  font-size: 0.85rem;
}
.tax-list > div:last-child {
  border-bottom: 0;
}
.tax-list dt {
  color: var(--muted);
}
.tax-list dd {
  margin: 0;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
}
.tax-list-total dt,
.tax-list-total dd {
  color: var(--ink);
  font-weight: 690;
}
.tax-booking-card {
  padding: 0;
  overflow: hidden;
  margin-bottom: 16px;
}
.tax-table-heading {
  align-items: flex-end;
  padding: 18px 20px 14px;
}
.tax-filters {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.tax-table-scroll {
  overflow: auto;
  position: relative;
}
.tax-table-scroll table {
  min-width: 630px;
}
.tax-table-scroll a {
  color: var(--primary);
  font-weight: 620;
}
.tax-table-scroll a:hover {
  text-decoration: underline;
}
.tax-amount {
  font-weight: 650;
}
.tax-source {
  display: inline-block;
  background: var(--canvas);
  padding: 3px 7px;
  border-radius: 5px;
  color: var(--muted);
  font-size: 0.77rem;
}
.tax-scenario > .surface-heading {
  align-items: flex-start;
}
.scenario-content {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.08fr);
  align-items: start;
  gap: 22px;
}
.scenario-inputs {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 10px;
}
.scenario-inputs .tax-wide {
  grid-column: 1/-1;
}
.scenario-stock-note {
  font-size: 0.78rem;
  color: var(--muted);
  line-height: 1.4;
}
.scenario-results {
  border: 1px solid var(--line);
  border-radius: 8px;
  background: #fcfcfe;
  padding: 13px 15px;
  min-width: 0;
}
.scenario-score {
  display: grid;
  gap: 4px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--line);
}
.scenario-score > span {
  font-size: 0.83rem;
  font-weight: 620;
  color: var(--muted);
}
.scenario-score strong {
  font-size: clamp(1.35rem, 3vw, 1.8rem);
  color: var(--primary);
  letter-spacing: -0.04em;
  font-variant-numeric: tabular-nums;
}
.scenario-score p,
.scenario-footnote {
  font-size: 0.76rem;
  color: var(--muted);
  line-height: 1.45;
}
.scenario-footnote {
  margin-top: 6px;
}
.scenario-error {
  color: var(--negative);
  font-size: 0.86rem;
}
.scenario-context {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  margin-top: 16px;
  padding: 12px 13px;
  border-radius: 8px;
  background: #f6f5fb;
  color: var(--muted);
  font-size: 0.79rem;
  line-height: 1.45;
}
.scenario-context > span {
  flex: none;
  color: var(--primary);
  font-size: 16px;
  margin-top: 2px;
}
.scenario-context strong {
  color: var(--ink);
  font-weight: 660;
}
.scenario-context p {
  margin: 5px 0 0;
}
.scenario-context a {
  color: var(--primary);
  text-decoration: underline;
  text-underline-offset: 2px;
}
@media (max-width: 1050px) {
  .tax-grid-metrics {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 760px) {
  .tax-split,
  .scenario-content {
    grid-template-columns: minmax(0, 1fr);
  }
  .tax-table-heading {
    align-items: flex-start;
    flex-direction: column;
  }
}
@media (max-width: 560px) {
  .tax-card:not(.tax-booking-card),
  .tax-table-heading {
    padding: 14px;
  }
  .tax-metric {
    padding: 13px;
  }
  .tax-scenario > .surface-heading {
    flex-direction: column;
  }
  .scenario-inputs {
    gap: 10px 8px;
  }
}
</style>
