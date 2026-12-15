<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { numberFormat, tone } from '~/shared/utils/format'
import { decimalNumber, type ApiAnnualComparison } from '~/features/portfolio/api/portfolio-api-model'

const { baseCurrency, money, signedMoney } = usePortfolioCurrency()

const props = defineProps<{ comparison: ApiAnnualComparison[] }>()
const route = useRoute()
const years = computed(() => props.comparison.map((row) => ({ value: row.year, label: String(row.year) })))
const selected = computed(() => props.comparison.find((row) => String(row.year) === route.params.year))
const selectedYear = computed(() => selected.value?.year)

useSeoMeta({
  title: () =>
    selectedYear.value ? `Jahresbericht ${selectedYear.value} | Stockify` : 'Jahresbericht nicht verfügbar | Stockify',
})

const { report: backendReport, status: reportStatus, reload } = useAnnualPortfolioReport(selectedYear)
const bookingMetrics = computed(() => {
  const annual = backendReport.value
  if (!annual) return []
  const totals = annual.totals
  const priceProfit = decimalNumber(selected.value?.priceProfit ?? null)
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

function printReport() {
  window.print()
}
</script>

<template>
  <div class="report-detail">
    <NuxtLink
      :to="pagePaths.annualReports"
      class="report-back inline-flex items-center gap-1 justify-self-start text-sm font-medium text-primary hover:underline"
    >
      <UIcon name="i-lucide-arrow-left" aria-hidden="true" /> Zum Jahresvergleich
    </NuxtLink>
    <div v-if="selectedYear === undefined" class="surface empty-state">
      <h1>Jahresbericht nicht verfügbar</h1>
      <p>Wähle im Jahresvergleich ein Jahr mit verfügbaren Daten.</p>
    </div>
    <template v-else>
      <header class="view-heading detail-heading">
        <h1>Jahresbericht {{ selectedYear }}</h1>
        <div class="report-controls">
          <USelect
            :model-value="selectedYear"
            :items="years"
            aria-label="Berichtsjahr"
            size="lg"
            @update:model-value="navigateTo(pagePaths.annualReport($event))"
          />
          <UButton
            type="button"
            size="lg"
            color="neutral"
            variant="outline"
            icon="i-lucide-printer"
            @click="printReport"
            >Drucken / PDF sichern</UButton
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
            <p>Beträge in {{ baseCurrency }}</p>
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
    </template>
  </div>
</template>

<style scoped>
.report-detail {
  display: grid;
  gap: 18px;
  min-width: 0;
}
.detail-heading {
  margin: 0;
  flex-wrap: wrap;
  gap: 10px;
}
.report-controls {
  display: flex;
  flex-wrap: wrap;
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
  .report-back,
  .report-controls {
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
