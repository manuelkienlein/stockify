<script setup lang="ts">
import { cashMovement, transactionLabels, type Transaction } from '~/shared/domain/portfolio-data'
import { longDate, money, numberFormat, shortDate } from '~/shared/utils/format'
import { apiError } from '~/shared/api/http'

const { assets, overview, removeTransaction } = usePortfolio()
const route = useRoute()
const router = useRouter()
const toast = useToast()
const manualOpen = ref(false)
const importOpen = ref(false)
const deleteOpen = ref(false)
const voidReason = ref('')
const deleteCandidate = ref<Transaction>()
const deleting = ref(false)
const {
  term,
  kind,
  year,
  page,
  total,
  pageCount,
  filteredRange,
  visibleRows,
  lastBrokerImport,
  loading,
  exporting,
  error,
  exportRows,
  reload,
} = useTransactionTable()
const assetsById = computed(() => new Map(assets.value.map((asset) => [asset.id, asset])))
const lastImportTime = computed(() => {
  if (!lastBrokerImport.value) return ''
  const date = new Date(lastBrokerImport.value.date)
  return Number.isFinite(date.valueOf())
    ? new Intl.DateTimeFormat('de-DE', { dateStyle: 'medium', timeStyle: 'short' }).format(date)
    : ''
})
const shares = new Intl.NumberFormat('de-DE', { maximumFractionDigits: 10 })
const signedShares = new Intl.NumberFormat('de-DE', { maximumFractionDigits: 10, signDisplay: 'exceptZero' })

const styleFor = {
  buy: { icon: 'i-lucide-shopping-bag', tone: 'violet' },
  sell: { icon: 'i-lucide-trending-up', tone: 'blue' },
  dividend: { icon: 'i-lucide-coins', tone: 'green' },
  interest: { icon: 'i-lucide-percent', tone: 'green' },
  deposit: { icon: 'i-lucide-wallet', tone: 'green' },
  withdrawal: { icon: 'i-lucide-banknote', tone: 'orange' },
  fee: { icon: 'i-lucide-receipt-text', tone: 'orange' },
  tax: { icon: 'i-lucide-landmark', tone: 'orange' },
  taxRefund: { icon: 'i-lucide-landmark', tone: 'green' },
  split: { icon: 'i-lucide-split', tone: 'blue' },
} as const

const typeOptions = [
  { label: 'Alle Typen', value: 'all' },
  ...Object.entries(transactionLabels).map(([value, label]) => ({ value, label })),
]
const yearOptions = computed(() => [
  { label: 'Alle Jahre', value: 'all' },
  ...(overview.value?.years ?? []).map((year) => ({ value: String(year), label: String(year) })),
])

const stats = computed(() => [
  { label: 'Buchungen', value: numberFormat(overview.value?.total ?? 0, 0), icon: 'i-lucide-list', tone: 'violet' },
  { label: 'Kaufvolumen', value: money(Number(overview.value?.buys ?? 0)), ...styleFor.buy },
  { label: 'Verkaufsvolumen', value: money(Number(overview.value?.sales ?? 0)), ...styleFor.sell },
  { label: 'Dividenden und Zinsen', value: money(Number(overview.value?.income ?? 0)), ...styleFor.dividend },
])

watch(yearOptions, (options) => {
  if (!options.some((option) => option.value === year.value)) year.value = 'all'
})
watch(
  () => [route.query.new, route.query.import],
  ([manual, csv]) => {
    if (manual === '1') manualOpen.value = true
    else if (csv === '1') importOpen.value = true
  },
  { immediate: true },
)
watch(manualOpen, (value) => {
  if (!value) closeQuery('new')
})
watch(importOpen, (value) => {
  if (!value) closeQuery('import')
})
watch(deleteOpen, (value) => {
  if (!value) deleteCandidate.value = undefined
})

function resetFilters() {
  term.value = ''
  kind.value = 'all'
  year.value = 'all'
}

function closeQuery(key: 'new' | 'import') {
  if (route.query[key] !== '1') return
  const query = { ...route.query }
  delete query[key]
  void router.replace({ query })
}

function assetFor(transaction: Transaction) {
  return transaction.assetId ? assetsById.value.get(transaction.assetId) : undefined
}

function transactionSource(transaction: Transaction) {
  return transaction.source === 'CSV' && transaction.reference?.startsWith('tr:')
    ? 'Trade Republic'
    : transaction.source
}

function signedAmount(transaction: Transaction) {
  if (transaction.type === 'split') return '—'
  const net = cashMovement(transaction)
  return net > 0 ? `+${money(net)}` : money(net)
}

function confirmDelete(transaction: Transaction) {
  voidReason.value = ''
  deleteCandidate.value = transaction
  deleteOpen.value = true
}

async function deleteEntry() {
  if (!deleteCandidate.value || deleting.value) return
  deleting.value = true
  try {
    if (!(await removeTransaction(deleteCandidate.value.id, voidReason.value.trim()))) throw new Error()
    deleteOpen.value = false
    toast.add({ title: 'Buchung storniert', icon: 'i-lucide-trash-2' })
  } catch (error) {
    toast.add({ title: 'Buchung konnte nicht storniert werden', description: apiError(error), color: 'error' })
  } finally {
    deleting.value = false
  }
}
</script>

<template>
  <div class="transactions">
    <header class="view-heading transactions-heading">
      <div>
        <h1>Transaktionen</h1>
        <p class="view-subtitle">Trades, Dividenden und Zahlungen aus deinem Trade-Republic-Depot.</p>
      </div>
      <div class="transaction-actions">
        <UButton
          label="CSV importieren"
          icon="i-lucide-upload"
          color="neutral"
          variant="outline"
          size="lg"
          @click="importOpen = true"
        />
        <UButton label="Neue Transaktion" icon="i-lucide-plus" size="lg" @click="manualOpen = true" />
      </div>
    </header>

    <PortfolioSplits />
    <div v-if="lastBrokerImport" class="surface broker-last-import">
      <span class="transaction-icon" data-tone="green"><UIcon name="i-lucide-file-check" /></span>
      <div>
        <strong>Letzter Trade-Republic-Import</strong>
        <p>
          {{ lastImportTime }} · {{ lastBrokerImport.filename }} · {{ lastBrokerImport.added }}
          {{ lastBrokerImport.added === 1 ? 'neue Buchung' : 'neue Buchungen' }}
        </p>
      </div>
    </div>

    <section class="transaction-stats" aria-label="Transaktionen im Überblick">
      <article v-for="stat in stats" :key="stat.label" class="surface transaction-stat">
        <span class="transaction-icon" :data-tone="stat.tone"><UIcon :name="stat.icon" /></span>
        <div>
          <p>{{ stat.label }}</p>
          <strong>{{ stat.value }}</strong>
        </div>
      </article>
    </section>

    <section class="surface transaction-list" aria-labelledby="transaction-list-heading">
      <div class="transaction-toolbar">
        <div>
          <h2 id="transaction-list-heading">Transaktionsbuch</h2>
          <p>Alle Buchungen mit ihrem Nettobetrag in EUR.</p>
        </div>
        <UButton
          label="CSV exportieren"
          icon="i-lucide-download"
          color="neutral"
          variant="outline"
          :disabled="!total || loading || Boolean(error)"
          :loading="exporting"
          @click="exportRows"
        />
      </div>

      <div class="transaction-filters">
        <UInput
          v-model="term"
          maxlength="200"
          icon="i-lucide-search"
          placeholder="Nach Wertpapier oder Notiz suchen"
          aria-label="Transaktionen suchen"
          class="transaction-search"
        />
        <USelect v-model="kind" :items="typeOptions" aria-label="Buchungstyp filtern" class="transaction-filter" />
        <USelect v-model="year" :items="yearOptions" aria-label="Buchungsjahr filtern" class="transaction-filter" />
      </div>

      <p v-if="loading" class="empty-state" role="status">Buchungen werden geladen …</p>
      <UAlert v-else-if="error" color="error" title="Buchungen konnten nicht geladen werden" :description="error">
        <template #actions><UButton size="sm" label="Erneut laden" @click="reload" /></template>
      </UAlert>
      <div v-else-if="visibleRows.length" class="transaction-table-wrap">
        <table class="data-table transaction-table">
          <thead>
            <tr>
              <th scope="col">Datum</th>
              <th scope="col">Wertpapier / Zahlung</th>
              <th scope="col">Typ</th>
              <th scope="col" class="transaction-number">Stück</th>
              <th scope="col" class="transaction-number">Gebühr</th>
              <th scope="col" class="transaction-number">Nettobetrag</th>
              <th scope="col">Quelle</th>
              <th scope="col"><span class="sr-only">Aktionen</span></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="transaction in visibleRows" :key="transaction.id">
              <td class="transaction-date">{{ longDate(transaction.date) }}</td>
              <td>
                <div class="transaction-asset">
                  <span class="transaction-icon transaction-row-icon" :data-tone="styleFor[transaction.type].tone"
                    ><UIcon :name="styleFor[transaction.type].icon"
                  /></span>
                  <div class="transaction-asset-label">
                    <NuxtLink v-if="assetFor(transaction)" :to="`/research/${transaction.assetId}`">{{
                      assetFor(transaction)?.name
                    }}</NuxtLink>
                    <strong v-else>Verrechnungskonto</strong>
                    <small v-if="transaction.settlement" class="transaction-original">
                      Brutto {{ transaction.settlement.amount }} {{ transaction.settlement.currency }}
                      <template v-if="transaction.settlement.unitPrice">
                        · Kurs {{ transaction.settlement.unitPrice }} {{ transaction.settlement.currency }}</template
                      >
                      · Gebühr {{ transaction.settlement.fee }} {{ transaction.settlement.currency }}<br />
                      {{ transaction.settlement.eurPerUnit }} EUR je Einheit
                    </small>
                    <small v-if="assetFor(transaction) || transaction.note" :title="transaction.note"
                      >{{ assetFor(transaction)?.symbol }}{{ assetFor(transaction) && transaction.note ? ' · ' : ''
                      }}{{ transaction.note }}</small
                    >
                  </div>
                </div>
              </td>
              <td>
                <span class="transaction-type" :data-tone="styleFor[transaction.type].tone">{{
                  transactionLabels[transaction.type]
                }}</span>
              </td>
              <td class="transaction-number">
                {{
                  transaction.quantity === undefined
                    ? '—'
                    : (transaction.type === 'split' ? signedShares : shares).format(transaction.quantity)
                }}
              </td>
              <td class="transaction-number">{{ transaction.fee ? money(transaction.fee) : '—' }}</td>
              <td
                class="transaction-number transaction-amount"
                :class="{ 'transaction-inflow': cashMovement(transaction) > 0 }"
              >
                {{ signedAmount(transaction) }}
              </td>
              <td class="transaction-source">{{ transactionSource(transaction) }}</td>
              <td>
                <UButton
                  icon="i-lucide-trash-2"
                  color="neutral"
                  variant="ghost"
                  size="sm"
                  :aria-label="`Buchung vom ${shortDate(transaction.date)} stornieren`"
                  @click="confirmDelete(transaction)"
                />
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-else class="empty-state transaction-empty">
        <span class="transaction-icon" data-tone="violet"><UIcon name="i-lucide-list-filter" /></span>
        <strong>{{ overview?.total ? 'Keine passenden Buchungen' : 'Das Transaktionsbuch ist leer' }}</strong>
        <p>
          {{
            overview?.total
              ? 'Passe die Suche oder die Filter an.'
              : 'Erfasse eine Buchung oder importiere deine CSV-Datei.'
          }}
        </p>
        <UButton
          v-if="overview?.total"
          label="Filter zurücksetzen"
          color="neutral"
          variant="outline"
          @click="resetFilters"
        />
        <UButton v-else label="CSV importieren" icon="i-lucide-upload" @click="importOpen = true" />
      </div>
      <div v-if="total && !loading && !error" class="transaction-pagination">
        <span>{{ filteredRange }} Buchungen</span>
        <div v-if="pageCount > 1" class="transaction-page-controls" aria-label="Seitennavigation">
          <UButton
            icon="i-lucide-chevron-left"
            color="neutral"
            variant="outline"
            size="sm"
            aria-label="Vorherige Seite"
            :disabled="page === 1"
            @click="page -= 1"
          />
          <span>Seite {{ page }} von {{ pageCount }}</span>
          <UButton
            icon="i-lucide-chevron-right"
            color="neutral"
            variant="outline"
            size="sm"
            aria-label="Nächste Seite"
            :disabled="page === pageCount"
            @click="page += 1"
          />
        </div>
      </div>
    </section>

    <TransactionsManual v-model:open="manualOpen" />
    <PendingImports />
    <TransactionsImport v-model:open="importOpen" />
    <UModal
      v-model:open="deleteOpen"
      title="Buchung stornieren?"
      :dismissible="!deleting"
      :close="!deleting"
      :description="
        deleteCandidate
          ? `${transactionLabels[deleteCandidate.type]} vom ${longDate(deleteCandidate.date)} wird storniert und bleibt im Buchungsjournal nachvollziehbar. Der Depotwert wird anschließend neu berechnet.`
          : 'Die Buchung wird storniert und bleibt im Buchungsjournal nachvollziehbar.'
      "
    >
      <template #body>
        <label
          >Stornogrund (optional)
          <UTextarea v-model="voidReason" maxlength="500" :disabled="deleting" class="mt-2 w-full" />
        </label>
      </template>
      <template #footer>
        <div class="transaction-delete-actions">
          <UButton
            label="Abbrechen"
            color="neutral"
            variant="outline"
            :disabled="deleting"
            @click="deleteOpen = false"
          />
          <UButton
            label="Buchung stornieren"
            icon="i-lucide-trash-2"
            color="error"
            :loading="deleting"
            @click="deleteEntry"
          />
        </div>
      </template>
    </UModal>
  </div>
</template>

<style scoped>
.transactions {
  display: grid;
  gap: 1.35rem;
}
.transactions-heading {
  margin-bottom: 0;
}
.transaction-actions,
.transaction-delete-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 0.55rem;
}
.transaction-actions {
  flex: 0 0 auto;
}
.transaction-delete-actions {
  justify-content: flex-end;
  width: 100%;
}
.broker-last-import {
  display: flex;
  align-items: center;
  gap: 0.75rem;
  padding: 0.65rem 0.85rem;
  overflow-wrap: anywhere;
}
.broker-last-import p {
  margin: 0;
  color: var(--muted);
  font-size: 0.875rem;
}
.transaction-stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 0.9rem;
}
.transaction-stat {
  display: flex;
  align-items: center;
  gap: 0.75rem;
  padding: 0.9rem 1rem;
  min-width: 0;
}
.transaction-stat p,
.transaction-toolbar p {
  margin: 0;
  color: var(--muted);
  font-size: 0.875rem;
}
.transaction-stat strong {
  display: block;
  color: var(--ink);
  font-size: clamp(1.05rem, 2vw, 1.3rem);
  font-weight: 680;
  letter-spacing: -0.03em;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.transaction-icon,
.transaction-type {
  --label-ink: #5f46ce;
  --label-bg: #f0ecff;
  background: var(--label-bg);
  color: var(--label-ink);
}
[data-tone='green'] {
  --label-ink: #087b5e;
  --label-bg: #e9f8f2;
}
[data-tone='blue'] {
  --label-ink: #285cae;
  --label-bg: #ebf3ff;
}
[data-tone='orange'] {
  --label-ink: #8f4e18;
  --label-bg: #fff2e4;
}
.transaction-icon {
  display: inline-grid;
  flex: none;
  place-content: center;
  width: 2.55rem;
  height: 2.55rem;
  border-radius: 0.72rem;
  font-size: 1.15rem;
}
.transaction-list {
  min-width: 0;
  overflow: hidden;
}
.transaction-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 0.65rem;
  padding: 1.05rem 1.15rem 0.8rem;
}
.transaction-toolbar h2 {
  margin: 0;
  font-size: 1.0625rem;
  font-weight: 700;
  color: var(--ink);
}
.transaction-toolbar p {
  margin-top: 0.2rem;
}
.transaction-filters {
  display: flex;
  flex-wrap: wrap;
  gap: 0.5rem;
  padding: 0 1.15rem 1rem;
}
.transaction-search {
  width: min(100%, 19rem);
}
.transaction-filter {
  min-width: 7rem;
}
.transaction-table-wrap {
  position: relative;
  overflow: auto;
}
.transaction-table {
  min-width: 48rem;
}
.transaction-table th,
.transaction-table td {
  padding: 0.68rem 0.65rem;
  text-align: left;
  white-space: nowrap;
  font-size: 0.875rem;
}
.transaction-table th:first-child,
.transaction-table td:first-child {
  padding-left: 1.15rem;
}
.transaction-table th:last-child,
.transaction-table td:last-child {
  padding-right: 1rem;
}
.transaction-table .transaction-number {
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.transaction-date,
.transaction-source {
  color: var(--muted);
}
.transaction-amount {
  font-weight: 615;
  color: var(--ink);
}
.transaction-inflow {
  color: var(--positive);
}
.transaction-asset {
  display: flex;
  align-items: center;
  gap: 0.6rem;
  min-width: 0;
}
.transaction-row-icon {
  width: 2.05rem;
  height: 2.05rem;
  font-size: 0.95rem;
  border-radius: 0.6rem;
}
.transaction-asset-label {
  display: grid;
  gap: 0.05rem;
  min-width: 0;
  max-width: 16rem;
}
.transaction-asset-label a,
.transaction-asset-label strong {
  font-weight: 625;
  color: var(--ink);
}
.transaction-asset-label a:hover {
  text-decoration: underline;
  color: var(--primary);
}
.transaction-asset-label .transaction-original {
  white-space: normal;
  overflow-wrap: anywhere;
}
.transaction-asset-label small {
  overflow: hidden;
  text-overflow: ellipsis;
  font-size: 0.8125rem;
  color: var(--muted);
}
.transaction-type {
  display: inline-block;
  padding: 0.18rem 0.5rem;
  border-radius: 0.45rem;
  font-weight: 560;
  font-size: 0.8125rem;
}
.transaction-pagination {
  display: flex;
  justify-content: space-between;
  gap: 0.75rem;
  align-items: center;
  min-height: 3.15rem;
  padding: 0.6rem 1.15rem;
  border-top: 1px solid var(--line);
  font-size: 0.875rem;
  color: var(--muted);
}
.transaction-page-controls {
  display: flex;
  align-items: center;
  gap: 0.6rem;
}
.transaction-empty {
  display: grid;
  justify-items: center;
  gap: 0.5rem;
  padding: 2.3rem 1rem;
  text-align: center;
}
.transaction-empty strong,
.transaction-empty p {
  margin: 0;
}
.transaction-empty p {
  color: var(--muted);
}
@media (max-width: 1000px) {
  .transaction-stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (max-width: 560px) {
  .transactions {
    gap: 1rem;
  }
  .transaction-stats {
    gap: 0.55rem;
  }
  .transaction-stat {
    padding: 0.68rem 0.55rem;
    gap: 0.4rem;
  }
  .transaction-stat .transaction-icon {
    width: 1.95rem;
    height: 1.95rem;
    font-size: 0.9rem;
  }
  .transaction-stat p {
    font-size: 0.8125rem;
  }
  .transaction-toolbar {
    align-items: flex-start;
  }
  .transaction-search {
    width: 100%;
  }
  .transaction-filters,
  .transaction-toolbar,
  .transaction-pagination {
    padding-left: 0.8rem;
    padding-right: 0.8rem;
  }
}
</style>
