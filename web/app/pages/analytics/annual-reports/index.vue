<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { longDate, percent, tone } from '~/shared/utils/format'
import { decimalNumber, type ApiAnnualComparison } from '~/features/portfolio/api/portfolio-api-model'

const { money, signedMoney } = usePortfolioCurrency()

defineProps<{ comparison: ApiAnnualComparison[] }>()
useSeoMeta({ title: 'Jahresberichte | Stockify' })

definePageMeta({
  middleware(to) {
    const year = to.query.year
    if (typeof year === 'string' && /^\d{4}$/.test(year)) {
      return navigateTo(pagePaths.annualReport(Number(year)), { replace: true })
    }
  },
})
</script>

<template>
  <div class="annual-report-page">
    <header class="view-heading report-heading">
      <div>
        <h1>Jahresberichte</h1>
        <p class="view-subtitle">Wähle ein Jahr für den ausführlichen Bericht.</p>
      </div>
    </header>

    <section class="surface year-comparison" aria-labelledby="annual-comparison-heading">
      <header class="surface-heading">
        <div>
          <h2 id="annual-comparison-heading">Jahresvergleich</h2>
          <p>
            Der Kurserfolg zeigt realisierte und offene Kursbewegungen vor Gebühren und Steuern. Zinsen und Dividenden
            stehen im Detailbericht. Die Vermögensänderung umfasst auch Ein- und Auszahlungen. Die zeitgewichtete
            Rendite rechnet deren Einfluss heraus.
          </p>
        </div>
      </header>
      <template v-if="comparison.length">
        <ResponsiveTable class="comparison-scroll" label="Jahresvergleich">
          <table class="data-table row-cards">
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
              <tr v-for="row in comparison" :key="row.year">
                <th scope="row">
                  <NuxtLink :to="pagePaths.annualReport(row.year)" :aria-label="`Jahresbericht ${row.year}`">
                    {{ row.year }} <UIcon name="i-lucide-arrow-right" aria-hidden="true" />
                  </NuxtLink>
                  <small v-if="row.staleMarketPrice || row.staleFx" class="price-note"
                    ><UIcon name="i-lucide-triangle-alert" aria-hidden="true" />
                    {{
                      row.staleMarketPrice && row.staleFx
                        ? 'Ältere Kurse'
                        : row.staleMarketPrice
                          ? 'Älterer Wertpapierkurs'
                          : 'Älterer Wechselkurs'
                    }}</small
                  >
                  <small v-if="!row.completeYear">Bis {{ longDate(row.through) }}</small>
                </th>
                <td data-label="Vermögen am Stichtag" class="numeric">{{ money(decimalNumber(row.closingValue)) }}</td>
                <td data-label="Vermögensänderung" class="numeric" :class="tone(decimalNumber(row.change))">
                  {{ signedMoney(decimalNumber(row.change)) }}
                  <small v-if="row.changePct != null">{{ percent(decimalNumber(row.changePct), 2, true) }}</small>
                </td>
                <td data-label="Einzahlungen" class="numeric">{{ money(decimalNumber(row.deposits)) }}</td>
                <td data-label="Auszahlungen" class="numeric">{{ money(decimalNumber(row.withdrawals)) }}</td>
                <td data-label="Kursergebnis" class="numeric" :class="tone(decimalNumber(row.priceProfit))">
                  {{ signedMoney(decimalNumber(row.priceProfit)) }}
                </td>
                <td data-label="Rendite (zeitgewichtet)" class="numeric" :class="tone(decimalNumber(row.returnPct))">
                  {{ percent(decimalNumber(row.returnPct), 2, true) }}
                </td>
                <td data-label="Abgeführte Steuern" class="numeric">
                  {{ money(decimalNumber(row.taxPaid)) }}
                  <small v-if="Number(row.taxRefunded) > 0"
                    >{{ money(decimalNumber(row.taxRefunded)) }} erstattet</small
                  >
                </td>
              </tr>
            </tbody>
          </table>
        </ResponsiveTable>
        <p v-if="comparison.some((row) => row.staleMarketPrice || row.staleFx)" class="mt-3 text-sm text-amber-900">
          In den markierten Jahren waren einzelne Kurse älter als vier Tage. Die Bewertung verwendet jeweils den letzten
          verfügbaren Kurs.
        </p>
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
.comparison-scroll :is(td, th) {
  vertical-align: top;
}
.comparison-scroll th a {
  display: inline-flex;
  min-height: 32px;
  gap: 6px;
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
.comparison-scroll .price-note {
  color: var(--color-amber-900);
}
.comparison-caption {
  margin-top: 9px;
}
</style>
