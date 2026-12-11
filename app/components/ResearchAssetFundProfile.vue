<script setup lang="ts">
import type { FundProfile, Weight } from '~/utils/asset-fundamentals'
import type { Asset, PricePoint } from '~/utils/portfolio-data'
import { demoDate } from '~/utils/portfolio-data'
import { longDate, money, numberFormat, percent, tone } from '~/utils/format'

const props = defineProps<{ asset: Asset; profile: FundProfile; quotes: PricePoint[] }>()
const breakdown = ref<'regions' | 'segments' | 'holdings'>('regions')
const fundOptions = computed(() => [
  { value: 'regions' as const, label: 'Länder' },
  { value: 'segments' as const, label: props.asset.category === 'Anleihen-ETF' ? 'Anleihetypen' : 'Sektoren' },
  { value: 'holdings' as const, label: props.asset.category === 'Anleihen-ETF' ? 'Top-Emittenten' : 'Top-Positionen' },
])

const facts = computed(() => [
  { label: 'Anbieter', value: props.profile.issuer },
  { label: 'Vergleichsindex', value: props.profile.index },
  { label: 'Laufende Kosten · TER/OCF', value: `${percent(props.profile.expenseRatio)} p. a.` },
  { label: 'Ertragsverwendung', value: props.profile.allocation },
  { label: 'Replikation', value: props.profile.replication },
  { label: 'Anteilsklassenwährung', value: props.profile.shareClassCurrency },
  { label: 'Währungsabsicherung', value: props.profile.hedging },
  { label: 'Domizil', value: props.profile.domicile },
  { label: 'Auflage der Anteilsklasse', value: longDate(props.profile.inception) },
])

const composition = computed<Weight[]>(() => props.profile[breakdown.value])
const biggestWeight = computed(() => Math.max(1, ...composition.value.map(item => item.share)))
const previewYears = computed(() => {
  const grouped = new Map<string, PricePoint[]>()
  for (const quote of props.quotes) {
    const year = quote.date.slice(0, 4)
    const observations = grouped.get(year) ?? []
    observations.push(quote)
    grouped.set(year, observations)
  }

  let previousClose: number | undefined
  return [...grouped].map(([year, quotes]) => {
    const first = quotes[0]!
    const last = quotes.at(-1)!
    const variation = (last.close / (previousClose ?? first.close) - 1) * 100
    previousClose = last.close
    const period = first.date.endsWith('-01-01') && last.date.endsWith('-12-31')
      ? 'Kalenderjahr'
      : `${longDate(first.date)} – ${longDate(last.date)}`
    const distributions = props.profile.distributions
      .filter(payout => payout.payDate.startsWith(year))
      .reduce((sum, payout) => sum + payout.amount, 0)
    return { year, period, variation, close: last.close, distributions }
  }).reverse()
})

const payments = computed(() => [...props.profile.distributions].reverse())
const compactMoney = new Intl.NumberFormat('de-DE', {
  style: 'currency', currency: 'EUR', notation: 'compact', maximumFractionDigits: 2,
})
</script>

<template>
  <div class="fund-panels">
    <div class="fund-grid">
      <section class="surface fund-card">
        <div class="surface-heading fund-heading">
          <div>
            <h2>Fondsprofil</h2>
            <p>Stammdaten der Anteilsklasse · {{ asset.isin }}</p>
          </div>
          <UButton :to="profile.source" target="_blank" rel="noopener noreferrer" icon="i-lucide-external-link" variant="outline" color="neutral" size="sm">Anbieterprofil</UButton>
        </div>
        <dl class="fund-facts">
          <div v-for="fact in facts" :key="fact.label">
            <dt>{{ fact.label }}</dt><dd>{{ fact.value }}</dd>
          </div>
        </dl>
        <div class="fund-snapshots">
          <div><span>Fondsvolumen · Demo</span><strong>{{ compactMoney.format(profile.amountManaged) }}</strong></div>
          <div><span>Anzahl Positionen · Demo</span><strong>{{ numberFormat(profile.holdingsCount, 0) }}</strong></div>
        </div>
      </section>

      <section class="surface fund-card">
        <div class="surface-heading fund-heading">
          <div><h2>Zusammensetzung</h2><p>Beispielgewichtungen in Prozent des Fonds</p></div>
          <span class="tag">Demo</span>
        </div>
        <div class="composition-control">
          <USelect v-model="breakdown" aria-label="Art der Fondsaufteilung" :items="fundOptions" />
        </div>
        <ul class="weight-list" :aria-label="fundOptions.find(option => option.value === breakdown)?.label">
          <li v-for="weight in composition" :key="weight.label">
            <div class="weight-text"><span>{{ weight.label }}</span><strong>{{ percent(weight.share, 1) }}</strong></div>
            <div class="weight-track" aria-hidden="true"><div :style="{ width: `${weight.share / biggestWeight * 100}%` }" /></div>
          </li>
        </ul>
      </section>
    </div>

    <section class="surface fund-card fund-table-card">
      <div class="surface-heading fund-heading">
        <div><h2>Wertentwicklung im Jahresvergleich</h2><p>Simulierte Schlusskurse in EUR · Kursrendite ohne Ausschüttungen</p></div>
        <span class="tag">Demo</span>
      </div>
      <div class="fund-table-scroll" tabindex="0" role="region" aria-label="Jahresübersicht horizontal scrollen">
        <table class="data-table">
          <thead><tr><th>Jahr</th><th>Verfügbare Kurse</th><th class="numeric">Schlusskurs</th><th class="numeric">Kursrendite</th><th class="numeric">Ausschüttung je Anteil</th></tr></thead>
          <tbody>
            <tr v-for="row in previewYears" :key="row.year">
              <td>{{ row.year }}</td><td>{{ row.period }}</td><td class="numeric">{{ money(row.close) }}</td>
              <td class="numeric" :class="tone(row.variation)">{{ percent(row.variation, 2, true) }}</td>
              <td class="numeric">{{ profile.allocation === 'Thesaurierend' ? '–' : money(row.distributions) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <section class="surface fund-card fund-table-card">
      <div class="surface-heading fund-heading">
        <div>
          <h2>Ausschüttungen</h2>
          <p>{{ profile.allocation === 'Thesaurierend' ? 'Erträge werden im Fonds wieder angelegt.' : `${profile.distributionFrequency} · Beispielbeträge je Anteil in EUR bis ${longDate(demoDate)}` }}</p>
        </div>
        <span v-if="payments.length" class="tag">Demo</span>
      </div>
      <div v-if="payments.length" class="fund-table-scroll" tabindex="0" role="region" aria-label="Ausschüttungstabelle horizontal scrollen">
        <table class="data-table">
          <thead><tr><th>Ex-Datum</th><th>Zahltag</th><th class="numeric">Ausschüttung je Anteil</th></tr></thead>
          <tbody><tr v-for="payment in payments" :key="payment.exDate"><td>{{ longDate(payment.exDate) }}</td><td>{{ longDate(payment.payDate) }}</td><td class="numeric">{{ money(payment.amount) }}</td></tr></tbody>
        </table>
      </div>
    </section>
  </div>
</template>

<style scoped>
.fund-panels { display: grid; gap: 16px; }
.fund-grid { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 16px; align-items: start; }
.fund-card { padding: 18px; }
.fund-heading { align-items: flex-start; }
.fund-heading p { margin-top: 3px; }
.fund-heading .tag { flex-shrink: 0; }
.fund-facts { margin-top: 12px; }
.fund-facts div { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1.15fr); gap: 12px; padding: 9px 0; border-top: 1px solid var(--line); font-size: .86rem; }
.fund-facts dt { color: var(--muted); }
.fund-facts dd { text-align: right; font-weight: 600; }
.fund-snapshots { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; margin-top: 10px; }
.fund-snapshots div { padding: 10px 12px; border-radius: 8px; background: #f7f5ff; display: grid; gap: 3px; }
.fund-snapshots span { color: var(--muted); font-size: .76rem; }
.fund-snapshots strong { color: #5641af; font-size: .98rem; }
.composition-control { margin: 14px 0; }
.weight-list { display: grid; gap: 12px; }
.weight-text { display: flex; justify-content: space-between; gap: 10px; margin-bottom: 4px; font-size: .86rem; }
.weight-text strong { font-variant-numeric: tabular-nums; white-space: nowrap; }
.weight-track { height: 6px; border-radius: 8px; background: #f1eef9; overflow: hidden; }
.weight-track div { height: 100%; background: #7d68ec; border-radius: 8px; }
.fund-table-card { padding: 0; overflow: hidden; }
.fund-table-card .fund-heading { padding: 16px 18px; }
.fund-table-scroll { overflow-x: auto; }
.fund-table-scroll table { min-width: max-content; }
@media (max-width: 860px) { .fund-grid { grid-template-columns: minmax(0, 1fr); } }
@media (max-width: 460px) { .fund-heading { flex-wrap: wrap; } }
</style>
