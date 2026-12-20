<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { transactionDecimal } from '~/features/transactions/utils/transaction-csv'
import { longDate } from '~/shared/utils/format'
import type { Action, Rate } from '~/shared/api/generated/stockify'

const apiBase = useApiBase()
const { refreshBackend } = usePortfolio()
const { items: assets, error: catalogIssue } = useAdminCatalogList()
const { currencies, loadCurrencies } = useCurrencyCodes()
const api = catalogClient(apiBase)
const toast = useToast()
const today = new Date().toLocaleDateString('sv-SE')
const initialInstrument = useRoute().query.instrumentId
const split = reactive({ instrumentId: '', exDate: today, newUnits: 2, oldUnits: 1 })
const rate = reactive({ currency: 'USD', target: 'EUR', date: today, value: '' })
const rates = ref<Rate[]>([])
const rateStatus = ref<'loading' | 'ready' | 'error'>('loading')
const currentRate = computed(() => rates.value.find((r) => r.date === rate.date && r.source === 'MANUAL'))
let ratesRequest = 0
const splitValid = computed(
  () =>
    [split.newUnits, split.oldUnits].every((n) => Number.isInteger(n) && n > 0) && split.newUnits !== split.oldUnits,
)
const actions = ref<Action[]>([])
const busy = ref(false)
const issue = ref('')
const instruments = computed(() =>
  assets.value.map((asset) => ({ label: asset.name + ' · ' + asset.symbol, value: asset.id })),
)
const foreign = computed(() => currencies.value.filter((code) => code !== rate.currency))

async function readRates() {
  const current = ++ratesRequest
  rateStatus.value = 'loading'
  rates.value = []
  if (!rate.date) return
  try {
    const rows = await api('listFxRates', {
      query: { baseCurrency: rate.currency, quoteCurrency: rate.target, to: rate.date },
    })
    if (current !== ratesRequest) return
    rates.value = rows
    rateStatus.value = 'ready'
  } catch {
    if (current === ratesRequest) rateStatus.value = 'error'
  }
}
async function readActions() {
  actions.value = await api('listCorporateActions', {})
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
watch(
  assets,
  (rows) => {
    if (
      !split.instrumentId &&
      typeof initialInstrument === 'string' &&
      rows.some((item) => item.id === initialInstrument)
    ) {
      split.instrumentId = initialInstrument
    }
  },
  { once: true },
)
onMounted(() => run(() => Promise.all([loadCurrencies(), readActions(), readRates()])))
watch([() => rate.currency, () => rate.target, () => rate.date], () => {
  rate.value = ''
  void readRates()
})

function swapCurrencies() {
  const previous = rate.currency
  rate.currency = rate.target
  rate.target = previous
}

async function saveSplit() {
  const { changed } = await api('createCorporateAction', {
    body: { ...split, source: 'MANUAL' },
  })
  toast.add({ title: changed ? 'Split gespeichert' : 'Split bereits vorhanden' })
  await Promise.all([readActions(), refreshBackend()])
}
function remove(action: Action) {
  if (!window.confirm(`Split für ${action.name} vom ${longDate(action.exDate)} entfernen?`)) return
  run(async () => {
    await api('deleteCorporateAction', { path: { id: action.id } })
    await Promise.all([readActions(), refreshBackend()])
  })
}
async function saveRate() {
  if (rateStatus.value !== 'ready') return
  const value = transactionDecimal(rate.value)
  if (!value || !Number.isFinite(Number(value)) || Number(value) <= 0) {
    issue.value = 'Gib einen positiven Wechselkurs an.'
    return
  }
  const { changed } = await api('upsertFxRates', {
    body: {
      baseCurrency: rate.currency,
      quoteCurrency: rate.target,
      source: 'MANUAL',
      rates: [{ date: rate.date, rate: value }],
    },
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
          Gib das Verhältnis von neuen zu bisherigen Anteilen an. Ab dem Ex-Tag berechnet Stockify Kurse und Bestände
          automatisch neu. Eine vorhandene Brokerbuchung hat Vorrang.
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
          <p class="wide rounded-lg bg-muted p-3 text-sm" role="status">
            <template v-if="splitValid"
              >Beispiel für 10 Stück · Danach
              {{ ((10 * split.newUnits) / split.oldUnits).toLocaleString('de-DE', { maximumSignificantDigits: 9 }) }}
              Stück.</template
            >
            <template v-else>{{
              split.newUnits && split.newUnits === split.oldUnits
                ? 'Die Stückzahl bleibt gleich.'
                : 'Gib zwei unterschiedliche positive ganze Zahlen ein.'
            }}</template>
          </p>
          <UButton
            class="wide"
            block
            type="submit"
            :label="splitValid ? `Split ${split.newUnits} für ${split.oldUnits} anlegen` : 'Split anlegen'"
            :disabled="busy || !split.instrumentId || !splitValid"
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
          Für jeden Handelstag gilt der zuletzt verfügbare Wechselkurs. Ist er älter als vier Kalendertage, zeigt
          Stockify einen Hinweis. Korrekturen können historische Depotwerte ändern. Abgerechnete Buchungen bleiben
          unverändert.
        </p>
        <form @submit.prevent="run(saveRate)">
          <UFormField label="Ausgangswährung" required>
            <USelectMenu
              v-model="rate.currency"
              :items="currencies.filter((c) => c !== rate.target)"
              :disabled="busy"
              class="w-full"
            />
          </UFormField>
          <UFormField label="Zielwährung" required>
            <USelectMenu v-model="rate.target" :items="foreign" :disabled="busy" class="w-full" />
          </UFormField>
          <UButton
            type="button"
            label="Währungen tauschen"
            icon="i-lucide-arrow-left-right"
            variant="outline"
            :disabled="busy"
            @click="swapCurrencies"
          />
          <UFormField label="Kurstag" required>
            <UInput
              v-model="rate.date"
              :disabled="busy"
              type="date"
              min="1900-01-01"
              max="2100-12-31"
              required
              class="w-full"
            />
          </UFormField>
          <UFormField class="wide" :label="`${rate.target} je 1 ${rate.currency}`" required>
            <UInput
              v-model="rate.value"
              :disabled="busy"
              inputmode="decimal"
              placeholder="z. B. 0,925"
              class="w-full"
              required
            />
          </UFormField>
          <p v-if="currentRate" role="status" class="wide rounded-lg bg-amber-50 p-3 text-sm text-amber-950">
            Manueller Kurs am {{ longDate(currentRate.date) }} · Bisher {{ currentRate.rate }} {{ rate.target }} je 1
            {{ currentRate.baseCurrency
            }}<template v-if="rate.value"> · Neu {{ rate.value }} {{ rate.target }}</template>
          </p>
          <UButton
            class="wide"
            block
            type="submit"
            :label="currentRate ? 'Manuellen Kurs aktualisieren' : 'Wechselkurs speichern'"
            :disabled="busy || rateStatus !== 'ready'"
          />
        </form>
        <h3>
          Kurse für {{ rate.currency }} → {{ rate.target }}
          <template v-if="rate.date">bis {{ longDate(rate.date) }}</template>
        </h3>
        <p v-if="!rate.date">Wähle einen Kurstag.</p>
        <p v-else-if="rateStatus === 'loading'" role="status">Kurse werden geladen …</p>
        <div v-else-if="rateStatus === 'error'" role="alert">
          Kurse konnten nicht geladen werden. <UButton variant="outline" @click="readRates()">Erneut laden</UButton>
        </div>
        <p v-else-if="!rates.length">Bis zu diesem Tag sind keine Kurse vorhanden.</p>
        <div v-for="item in rates.slice(0, 15)" :key="item.date + item.source" class="line">
          <div>
            {{ longDate(item.date) }}
            <p>{{ item.source }}</p>
          </div>
          <strong>{{ item.rate.replace('.', ',') }} {{ item.quoteCurrency }}</strong>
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
