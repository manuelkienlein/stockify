<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { transactionDecimal } from '~/features/transactions/utils/transaction-csv'
import { longDate } from '~/shared/utils/format'
import type { Action, Rate } from '~/shared/api/generated/stockify'

const apiBase = useApiBase()
const { items: assets, error: catalogIssue } = useAdminCatalogList()
const { currencies, loadCurrencies } = useCurrencyCodes()
const api = catalogClient(apiBase)
const toast = useToast()
const actionsPath = '/api/v1/catalog/corporate-actions'
const ratesPath = '/api/v1/catalog/fx-rates'
const today = new Date().toLocaleDateString('sv-SE')
const split = reactive({ instrumentId: '', exDate: today, newUnits: 2, oldUnits: 1 })
const rate = reactive({ currency: 'USD', date: today, value: '' })
const rates = ref<Rate[]>([])
const actions = ref<Action[]>([])
const busy = ref(false)
const issue = ref('')
const instruments = computed(() =>
  assets.value.map((asset) => ({ label: asset.name + ' · ' + asset.symbol, value: asset.id })),
)
const foreign = computed(() => currencies.value.filter((code) => code !== 'EUR'))

async function readRates() {
  const currency = rate.currency
  rates.value = []
  const rows = await api<Rate[]>(ratesPath, { query: { currency } })
  if (currency === rate.currency) rates.value = rows
}
async function readActions() {
  actions.value = await api<Action[]>(actionsPath)
}
async function run(work: () => Promise<unknown>) {
  if (busy.value) return
  busy.value = true
  issue.value = ''
  try {
    await work()
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    busy.value = false
  }
}
onMounted(() => run(() => Promise.all([loadCurrencies(), readActions(), readRates()])))
watch(
  () => rate.currency,
  () => {
    rate.value = ''
    readRates().catch((e) => {
      issue.value = apiError(e)
    })
  },
)

async function saveSplit() {
  const { changed } = await api<{ changed: number }>(actionsPath, {
    method: 'POST',
    body: { ...split, source: 'MANUAL' },
  })
  toast.add({ title: changed ? 'Split zur Prüfung freigegeben' : 'Split bereits vorhanden' })
  await readActions()
}
function remove(action: Action) {
  if (!window.confirm(`Split für ${action.name} vom ${longDate(action.exDate)} entfernen?`)) return
  run(async () => {
    await api(actionsPath + '/' + action.id, { method: 'DELETE' })
    await readActions()
  })
}
async function saveRate() {
  const eurPerUnit = transactionDecimal(rate.value)
  if (!eurPerUnit || Number(eurPerUnit) <= 0) {
    issue.value = 'Gib einen positiven Wechselkurs in EUR je Einheit an.'
    return
  }
  const { changed } = await api<{ changed: number }>(ratesPath, {
    method: 'POST',
    body: { currency: rate.currency, source: 'MANUAL', rates: [{ date: rate.date, eurPerUnit }] },
  })
  toast.add({ title: changed ? 'Wechselkurs gespeichert' : 'Wechselkurs unverändert' })
  await readRates()
}
</script>

<template>
  <div class="events">
    <header class="view-heading">
      <div>
        <h1>Splits &amp; Wechselkurse</h1>
        <p>Diese Daten gelten für alle Depots.</p>
      </div>
    </header>
    <UAlert
      v-if="issue || catalogIssue"
      color="error"
      variant="subtle"
      :description="issue || catalogIssue"
      role="alert"
    />
    <div class="columns">
      <section class="surface">
        <h2>Aktiensplit</h2>
        <p>
          Gib das Verhältnis von neuen zu bisherigen Anteilen an. Jeder Depotinhaber kann den Split unter Transaktionen
          prüfen und buchen.
        </p>
        <form @submit.prevent="run(saveSplit)">
          <UFormField class="wide" label="Wertpapier" required>
            <USelectMenu
              v-model="split.instrumentId"
              :items="instruments"
              value-key="value"
              placeholder="Wertpapier wählen"
              class="w-full"
            />
          </UFormField>
          <UFormField class="wide" label="Ex-Tag" required>
            <UInput v-model="split.exDate" class="w-full" type="date" min="1900-01-01" max="2100-12-31" required />
          </UFormField>
          <UFormField label="Neue Anteile" required>
            <UInput
              v-model.number="split.newUnits"
              type="number"
              min="1"
              max="2147483647"
              step="1"
              class="w-full"
              required
            />
          </UFormField>
          <UFormField label="Bisherige Anteile" required>
            <UInput
              v-model.number="split.oldUnits"
              type="number"
              min="1"
              max="2147483647"
              step="1"
              class="w-full"
              required
            />
          </UFormField>
          <UButton
            class="wide"
            block
            type="submit"
            label="Split anlegen"
            :disabled="busy || !split.instrumentId || split.newUnits === split.oldUnits"
          />
        </form>
        <h3>Erfasste Splits</h3>
        <p v-if="!actions.length">Keine Splits erfasst.</p>
        <div v-for="action in actions" :key="action.id" class="line">
          <div>
            {{ action.name }} · {{ action.newUnits }} für {{ action.oldUnits }}
            <p>{{ longDate(action.exDate) }} · {{ action.source }}</p>
          </div>
          <UButton
            color="neutral"
            variant="ghost"
            icon="i-lucide-trash-2"
            aria-label="Split entfernen"
            :disabled="busy"
            @click="remove(action)"
          />
        </div>
      </section>
      <section class="surface">
        <h2>Wechselkurs</h2>
        <p>
          Ein Kurs gilt am Kurstag und bis zu vier Kalendertage danach. Eine Korrektur aktualisiert historische
          Bewertungen. Abgerechnete Buchungen bleiben unverändert.
        </p>
        <form @submit.prevent="run(saveRate)">
          <UFormField label="Währung" required>
            <USelectMenu v-model="rate.currency" :items="foreign" :disabled="busy" class="w-full" />
          </UFormField>
          <UFormField label="Kurstag" required>
            <UInput v-model="rate.date" type="date" min="1900-01-01" max="2100-12-31" required class="w-full" />
          </UFormField>
          <UFormField class="wide" :label="`EUR je 1 ${rate.currency}`" required>
            <UInput v-model="rate.value" inputmode="decimal" placeholder="z. B. 0,925" class="w-full" required />
          </UFormField>
          <UButton class="wide" block type="submit" label="Wechselkurs speichern" :disabled="busy" />
        </form>
        <h3>Letzte Kurse für {{ rate.currency }}</h3>
        <p v-if="!rates.length">Keine Kurse für diese Währung vorhanden.</p>
        <div v-for="item in rates.slice(0, 15)" :key="item.date + item.source" class="line">
          <div>
            {{ longDate(item.date) }}
            <p>{{ item.source }}</p>
          </div>
          <strong>{{ item.eurPerUnit.replace('.', ',') }} EUR</strong>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.events,
.columns {
  display: grid;
  gap: 1.25rem;
}
.columns {
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 22rem), 1fr));
  align-items: start;
}
section {
  padding: clamp(1rem, 3vw, 1.5rem);
  min-width: 0;
}
h2,
h3 {
  font-weight: 650;
  margin-bottom: 0.45rem;
}
h2 {
  font-size: 1.15rem;
}
p {
  color: var(--muted);
  font-size: 0.88rem;
  line-height: 1.5;
}
form {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 1rem;
  margin: 1.25rem 0 1.75rem;
}
.wide {
  grid-column: 1 / -1;
}
.line {
  display: flex;
  gap: 1rem;
  justify-content: space-between;
  align-items: center;
  padding: 0.8rem 0;
  border-top: 1px solid var(--line);
  font-variant-numeric: tabular-nums;
  font-size: 0.9rem;
}
</style>
