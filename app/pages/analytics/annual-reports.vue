<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { longDate, money, numberFormat, percent, tone } from '~/shared/utils/format'
import { decimalNumber, type ApiAnnualComparison } from '~/features/portfolio/api/portfolio-api-model'

const route = useRoute()
const { backendRevision, readAnnualComparison } = usePortfolio()
const comparison = shallowRef<ApiAnnualComparison[]>([])
const comparisonStatus = ref<'loading' | 'ready' | 'error'>('loading')
const comparisonRetry = ref(0)

watch(
  [backendRevision, comparisonRetry],
  async (_, __, onCleanup) => {
    const request = new AbortController()
    onCleanup(() => request.abort())
    comparisonStatus.value = 'loading'
    try {
      const result = await readAnnualComparison(request.signal)
      if (request.signal.aborted) return
      comparison.value = result
      comparisonStatus.value = 'ready'
    } catch {
      if (!request.signal.aborted) comparisonStatus.value = 'error'
    }
  },
  { immediate: true },
)

const years = computed(() => comparison.value.map((row) => ({ value: row.year, label: String(row.year) })))

function reportLocation(year: number) {
  return { query: { ...route.query, year: String(year) }, hash: '#details' }
}

const selectedYear = computed<number | undefined>({
  get() {
    const requested = Number(typeof route.query.year === 'string' ? route.query.year : NaN)
    return comparison.value.some((row) => row.year === requested) ? requested : undefined
  },
  set(year) {
    if (year !== undefined) void navigateTo(reportLocation(year), { replace: true })
  },
})

useSeoMeta({
  title: () => (selectedYear.value ? `Jahresbericht ${selectedYear.value} | Stockify` : 'Jahresberichte | Stockify'),
})

const { report: backendReport, status: reportStatus, reload } = useAnnualPortfolioReport(selectedYear)
const bookingMetrics = computed(() => {
  const annual = backendReport.value
  if (!annual) return []
  const totals = annual.totals
  const priceProfit = decimalNumber(comparison.value.find((row) => row.year === annual.year)?.priceProfit ?? null)
  return [
    { label: 'Einzahlungen', value: money(Number(totals.deposits)), detail: 'Zugänge zum Verrechnungskonto' },
    { label: 'Auszahlungen', value: money(Number(totals.withdrawals)), detail: 'Abgänge vom Verrechnungskonto' },
    {
      label: 'Kursgewinn/-verlust',
      value: signedMoney(priceProfit),
      detail: 'Kurswirkung vor Gebühren und Steuern',
      tone: tone(priceProfit),
    },
    {
      label: 'Realisierter Ertrag',
      value: money(Number(totals.realizedProfit)),
      detail: annual.realizedProfitComplete ? 'FIFO vor Steuern' : 'Belegter Anteil · Historie unvollständig',
    },
    {
      label: 'Dividenden und Zinsen',
      value: money(Number(totals.dividends) + Number(totals.interest)),
      detail: 'Gebuchte Erträge',
    },
    { label: 'Steuerabzüge', value: money(Number(totals.taxPaid)), detail: 'Laut Transaktionsbuch' },
    { label: 'Steuererstattungen', value: money(Number(totals.taxRefunded)), detail: 'Laut Transaktionsbuch' },
    { label: 'Gebühren', value: money(Number(totals.fees)), detail: 'Handel und sonstige Kosten' },
    {
      label: 'Buchungen',
      value: numberFormat(totals.transactionCount, 0),
      detail: 'Inklusive separater Steuerbuchungen',
    },
  ]
})

function signedMoney(value: number | null) {
  return `${value !== null && value > 0 ? '+' : ''}${money(value)}`
}

function printReport() {
  window.print()
}
</script>

<template>
  <div class="annual-report-page">
    <header class="view-heading report-heading">
      <div>
        <h1>Jahresberichte</h1>
        <p class="view-subtitle">Vergleiche deine Ergebnisse über die Jahre.</p>
      </div>
    </header>

    <section class="surface year-comparison" aria-labelledby="annual-comparison-heading">
      <header class="surface-heading">
        <div>
          <h2 id="annual-comparison-heading">Jahresvergleich</h2>
          <p>
            Der Kurserfolg zeigt realisierte und offene Kursbewegungen vor Gebühren und Steuern. Zinsen und Dividenden
            stehen im Detailbericht.
          </p>
        </div>
      </header>
      <p v-if="comparisonStatus === 'loading'" class="empty-state" role="status">Die Jahresübersicht wird geladen …</p>
      <UAlert
        v-else-if="comparisonStatus === 'error'"
        color="warning"
        variant="subtle"
        title="Jahresübersicht konnte nicht geladen werden"
      >
        <template #actions>
          <UButton size="sm" color="neutral" variant="outline" @click="comparisonRetry++">Erneut laden</UButton>
        </template>
      </UAlert>
      <template v-else-if="comparison.length">
        <div class="comparison-scroll" tabindex="0" role="region" aria-label="Jahresvergleich horizontal scrollen">
          <table class="data-table">
            <thead>
              <tr>
                <th scope="col">Jahr</th>
                <th scope="col" class="numeric">Vermögen am Stichtag</th>
                <th scope="col" class="numeric">Vermögensänderung</th>
                <th scope="col" class="numeric">Einzahlungen</th>
                <th scope="col" class="numeric">Auszahlungen</th>
                <th scope="col" class="numeric">Kursgewinn/-verlust</th>
                <th scope="col" class="numeric">Rendite (zeitgewichtet)</th>
                <th scope="col" class="numeric">Abgeführte Steuern</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in comparison" :key="row.year" :class="{ 'is-selected': row.year === selectedYear }">
                <th scope="row">
                  <NuxtLink
                    :to="reportLocation(row.year)"
                    :aria-label="`Jahresbericht ${row.year} öffnen`"
                    :aria-current="row.year === selectedYear ? 'true' : undefined"
                  >
                    {{ row.year }} <UIcon name="i-lucide-arrow-up-right" />
                  </NuxtLink>
                  <small v-if="!row.completeYear">Bis {{ longDate(row.through) }}</small>
                </th>
                <td class="numeric">{{ money(decimalNumber(row.closingValue)) }}</td>
                <td class="numeric" :class="tone(decimalNumber(row.change))">
                  {{ signedMoney(decimalNumber(row.change)) }}
                  <small v-if="row.changePct != null">{{ percent(decimalNumber(row.changePct), 2, true) }}</small>
                </td>
                <td class="numeric">{{ money(decimalNumber(row.deposits)) }}</td>
                <td class="numeric">{{ money(decimalNumber(row.withdrawals)) }}</td>
                <td class="numeric" :class="tone(decimalNumber(row.priceProfit))">
                  {{ signedMoney(decimalNumber(row.priceProfit)) }}
                </td>
                <td class="numeric" :class="tone(decimalNumber(row.returnPct))">
                  {{ percent(decimalNumber(row.returnPct), 2, true) }}
                </td>
                <td class="numeric">
                  {{ money(decimalNumber(row.taxPaid)) }}
                  <small v-if="Number(row.taxRefunded) > 0"
                    >{{ money(decimalNumber(row.taxRefunded)) }} erstattet</small
                  >
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <p
          v-if="
            comparison.some(
              (row) =>
                row.closingValue == null || row.change == null || row.priceProfit == null || row.returnPct == null,
            )
          "
          class="comparison-caption"
        >
          Fehlende Kursdaten oder eine fehlende Ausgangsbasis lassen einzelne Kennzahlen offen.
        </p>
      </template>
      <div v-else class="empty-state">
        <p>Importiere einen Trade-Republic-Export, um einen Jahresbericht zu erstellen.</p>
        <UButton
          :to="pagePaths.importTransactions"
          class="mt-3"
          color="neutral"
          variant="outline"
          icon="i-lucide-upload"
          >CSV importieren</UButton
        >
      </div>
    </section>

    <section
      v-if="selectedYear !== undefined"
      id="details"
      class="report-detail"
      aria-labelledby="annual-detail-heading"
    >
      <header class="surface-heading detail-heading">
        <h2 id="annual-detail-heading">Jahresbericht {{ selectedYear }}</h2>
        <div class="report-controls">
          <USelect v-model="selectedYear" :items="years" aria-label="Berichtsjahr" size="lg" />
          <UButton
            type="button"
            size="lg"
            color="neutral"
            variant="outline"
            icon="i-lucide-printer"
            @click="printReport"
            >Drucken</UButton
          >
        </div>
      </header>
      <PortfolioHistoryPanel :year="selectedYear" class="annual-history" />
      <UAlert
        v-if="reportStatus === 'error'"
        color="warning"
        variant="subtle"
        title="Jahresauswertung konnte nicht geladen werden"
      >
        <template #actions>
          <UButton size="sm" color="neutral" variant="outline" @click="reload">Erneut laden</UButton>
        </template>
      </UAlert>
      <UAlert
        v-else-if="backendReport && !backendReport.realizedProfitComplete"
        color="warning"
        variant="subtle"
        title="FIFO-Auswertung unvollständig"
        description="In den realisierten Ergebnissen erscheinen nur belegte Anschaffungskosten."
      />
      <p v-if="reportStatus === 'loading'" class="surface empty-state" role="status">
        Die Jahresbuchungen werden geladen …
      </p>
      <section v-if="backendReport" class="surface report-notes" aria-labelledby="broker-bookings-heading">
        <header class="surface-heading">
          <div>
            <h2 id="broker-bookings-heading">Buchungen und Kursergebnis {{ selectedYear }}</h2>
            <p>Trade-Republic-Depot · Beträge in EUR</p>
          </div>
        </header>
        <dl class="year-insights">
          <div v-for="metric in bookingMetrics" :key="metric.label">
            <dt>{{ metric.label }}</dt>
            <dd :class="metric.tone">{{ metric.value }}</dd>
            <dd class="metric-detail">{{ metric.detail }}</dd>
          </div>
        </dl>
      </section>
      <AnnualReportTrades v-if="backendReport" :report="backendReport" />
    </section>
  </div>
</template>

<style scoped>
.annual-report-page {
  display: grid;
  gap: 18px;
  min-width: 0;
}
.report-heading {
  margin: 0;
}
.year-comparison {
  padding: 17px 19px;
  min-width: 0;
}
.comparison-scroll {
  overflow: auto;
  margin: 12px -1px 0;
  border: 1px solid var(--line);
  border-radius: 9px;
}
.comparison-scroll table {
  min-width: 920px;
}
.comparison-scroll tbody th {
  background: transparent;
  text-align: left;
}
.comparison-scroll .is-selected {
  background: #f8f6ff;
}
.comparison-scroll :is(td, th) {
  vertical-align: top;
}
.comparison-scroll th a {
  display: inline-flex;
  gap: 4px;
  align-items: center;
  color: var(--primary);
  font-size: 0.94rem;
  font-weight: 700;
}
.comparison-scroll th a:hover {
  text-decoration: underline;
}
.comparison-scroll small,
.comparison-caption {
  display: block;
  color: var(--muted);
  font-size: 0.75rem;
  font-weight: 500;
}
.comparison-scroll small {
  margin-top: 2px;
}
.comparison-caption {
  margin-top: 9px;
}
.report-detail {
  display: grid;
  gap: 18px;
  min-width: 0;
  scroll-margin-top: 76px;
}
.detail-heading {
  flex-wrap: wrap;
  gap: 10px;
}
.report-controls {
  display: flex;
  flex: none;
  align-items: center;
  gap: 8px;
}
.annual-history {
  margin-block: 0;
}
.report-notes {
  padding: 17px 19px;
}
.year-insights {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
  margin-top: 12px;
}
.year-insights > div {
  display: grid;
  align-content: start;
  gap: 3px;
  border: 1px solid var(--line);
  padding: 10px;
  border-radius: 8px;
}
.year-insights dt {
  color: var(--muted);
  font-size: 0.8rem;
  font-weight: 600;
}
.year-insights dd {
  font-size: clamp(1.05rem, 2.4vw, 1.45rem);
  font-weight: 680;
  letter-spacing: -0.05em;
  font-variant-numeric: tabular-nums;
}
.year-insights .metric-detail {
  color: var(--muted);
  font-size: 0.75rem;
  font-weight: 400;
  letter-spacing: normal;
}
@media (max-width: 790px) {
  .year-insights {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media print {
  :global(.workspace .sidebar),
  :global(.workspace .topbar),
  .report-heading,
  .report-controls,
  .year-comparison {
    display: none !important;
  }
  :global(.workspace .work-area) {
    margin: 0 !important;
  }
  :global(.workspace .main-content) {
    padding: 0 !important;
  }
  .surface {
    break-inside: avoid;
  }
}
</style>
