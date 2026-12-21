<script setup lang="ts">
import { transactionLabels, type TransactionDraft } from '~/shared/domain/portfolio-data'
import { bookingAmount } from '~/features/portfolio/utils/display'

import { apiError } from '~/shared/api/http'
import {
  tradeAmount,
  transactionDate,
  transactionDecimal,
  transactionNumber,
} from '~/features/transactions/utils/transaction-csv'

const { baseCurrency, money } = usePortfolioCurrency()

defineProps<{ destination: string }>()
const open = defineModel<boolean>('open', { required: true })
const { catalogAssets: assets, addTransactions } = usePortfolio()
const { loadCatalog } = useInstrumentCatalog()
const { currencies, loadCurrencies } = useCurrencyCodes()
const toast = useToast()
type ManualTransactionType = Exclude<TransactionDraft['type'], 'split'>
const typeOptions = (Object.keys(transactionLabels) as TransactionDraft['type'][])
  .filter((type) => type !== 'split')
  .map((value) => ({ value, label: transactionLabels[value] }))
const assetOptions = computed(() =>
  assets.value.map((asset) => ({
    label: [asset.name, asset.symbol, asset.isin].filter(Boolean).join(' · '),
    value: asset.id,
  })),
)
const today = () => new Date().toLocaleDateString('sv-SE')

const draft = reactive({
  type: 'buy' as ManualTransactionType,
  date: today(),
  assetId: '',
  quantity: '',
  price: '',
  currency: baseCurrency.value,
  rate: '',
  amount: '',
  fee: '',
  note: '',
})
const field = ref('')
function invalid(key: string, message: string) {
  field.value = key
  issue.value = message
  nextTick(() =>
    document.querySelector<HTMLElement>(`#manual-transaction [data-field="${key}"] :is(input,button)`)?.focus(),
  )
}
function clearIssue() {
  field.value = ''
  issue.value = ''
}
const issue = ref('')
const saving = ref(false)
const uncertain = ref(false)
// Manual bookings with the same reference are matched by the ledger, including FX settlement.
let reference = ''
const isTrade = computed(() => draft.type === 'buy' || draft.type === 'sell')
const requiresAsset = computed(() => isTrade.value || draft.type === 'dividend')
const gross = computed(() => {
  const quantity = transactionDecimal(draft.quantity)
  const price = transactionDecimal(draft.price, draft.currency)
  return quantity && price && Number(quantity) > 0 && Number(price) > 0
    ? tradeAmount(quantity, price, draft.currency)
    : '0'
})

watch(
  open,
  (value) => {
    if (!value) return
    uncertain.value = false
    reference = 'manual:' + crypto.getRandomValues(new Uint32Array(4)).join('-')
    loadCatalog().catch(() => {
      issue.value = 'Der Instrumentenkatalog ist nicht verfügbar.'
    })
    loadCurrencies().catch(() => {
      issue.value = 'Die Währungsliste ist nicht verfügbar.'
    })
    Object.assign(draft, {
      type: 'buy',
      date: today(),
      assetId: '',
      quantity: '',
      price: '',
      currency: baseCurrency.value,
      rate: '',
      amount: '',
      fee: '',
      note: '',
    })
    clearIssue()
  },
  { immediate: true },
)

const preview = computed(() => {
  const amount = isTrade.value ? gross.value : transactionDecimal(draft.amount, draft.currency)
  const fee = isTrade.value ? transactionDecimal(draft.fee || '0', draft.currency) : '0'
  if (
    !amount ||
    !fee ||
    !Number.isFinite(Number(amount)) ||
    !Number.isFinite(Number(fee)) ||
    Number(amount) <= 0 ||
    Number(fee) < 0
  )
    return ''
  const original = bookingAmount({ type: draft.type, amount: Number(amount), fee: Number(fee) }, draft.currency)
  if (draft.currency === baseCurrency.value) return original
  const rate = transactionDecimal(draft.rate)
  if (!rate || !(Number(rate) > 0)) return ''
  // The ledger rounds principal and fee separately before calculating the settled cash movement.
  const converted = bookingAmount(
    {
      type: draft.type,
      amount: Number(tradeAmount(amount, rate, baseCurrency.value)),
      fee: Number(tradeAmount(fee, rate, baseCurrency.value)),
    },
    baseCurrency.value,
  )
  return `${converted} · ${original}`
})

async function save() {
  if (saving.value) return
  const date = transactionDate(draft.date)
  const exactAmount = isTrade.value ? gross.value : transactionDecimal(draft.amount, draft.currency)
  const amount = Number(exactAmount)
  const rate = transactionDecimal(draft.rate)
  const fee = isTrade.value ? transactionNumber(draft.fee || '0', draft.currency) : 0
  if (!date) return invalid('date', 'Gib ein gültiges Datum zwischen 1900 und 2100 ein.')
  if (requiresAsset.value && !assets.value.some((asset) => asset.id === draft.assetId))
    return invalid(
      'asset',
      assetOptions.value.length
        ? 'Wähle ein Wertpapier aus dem Katalog.'
        : 'Bitte die Verwaltung, das Wertpapier im Katalog anzulegen.',
    )
  if (draft.currency !== baseCurrency.value && (!rate || !(Number(rate) > 0)))
    return invalid('rate', `Gib den Abrechnungskurs in ${baseCurrency.value} je Einheit ein.`)
  if (isTrade.value && !(Number(transactionNumber(draft.quantity)) > 0))
    return invalid('quantity', 'Gib eine positive Stückzahl ein.')
  if (isTrade.value && !(Number(transactionNumber(draft.price, draft.currency)) > 0))
    return invalid('price', 'Gib einen positiven Kurs ein.')
  if (fee === undefined || fee < 0) return invalid('fee', 'Gib eine Gebühr ab 0 ein.')
  if (!Number.isFinite(amount) || amount <= 0)
    return invalid(isTrade.value ? 'price' : 'amount', 'Der Buchungsbetrag muss größer als null sein.')
  const confirmation = preview.value
  saving.value = true
  issue.value = ''
  try {
    const type = draft.type
    const result = await addTransactions([
      {
        type,
        reference,
        date,
        assetId: requiresAsset.value ? draft.assetId : undefined,
        quantity: isTrade.value ? transactionNumber(draft.quantity) : undefined,
        price: isTrade.value ? transactionNumber(draft.price, draft.currency) : undefined,
        amount,
        fee,
        exactAmounts: {
          amount: exactAmount!,
          fee: isTrade.value ? transactionDecimal(draft.fee || '0', draft.currency)! : '0',
          quantity: isTrade.value ? transactionDecimal(draft.quantity) : undefined,
          unitPrice: isTrade.value ? transactionDecimal(draft.price, draft.currency) : undefined,
        },
        foreign: draft.currency === baseCurrency.value ? undefined : { currency: draft.currency, exchangeRate: rate! },
        note: draft.note.trim() || undefined,
        source: 'Manuell',
      },
    ])
    if (result.added === 0) {
      issue.value = 'Die Buchung konnte nicht gespeichert werden.'
      return
    }
    toast.add({
      title: 'Buchung gespeichert',
      description: `${transactionLabels[type]} · ${confirmation}`,
      color: 'success',
      icon: 'i-lucide-circle-check',
    })
    open.value = false
  } catch (error) {
    const status = (error as { response?: { status: number } })?.response?.status
    if (!status || status >= 500 || status === 408) uncertain.value = true
    issue.value = uncertain.value
      ? 'Speicherung unklar. Prüfe das Transaktionsbuch oder sende dieselbe Buchung mit derselben Referenz erneut.'
      : apiError(error)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <UModal
    v-model:open="open"
    title="Transaktion erfassen"
    :description="`${destination} · Beträge und Gebühren werden in derselben Währung erfasst.`"
    :dismissible="!saving"
    :close="!saving"
    :ui="{ content: 'sm:max-w-lg' }"
  >
    <template #body>
      <form
        id="manual-transaction"
        class="manual-form"
        novalidate
        @submit.prevent="save"
        @input="clearIssue"
        @change="clearIssue"
      >
        <fieldset class="manual-fields min-w-0" :disabled="saving || uncertain">
          <UFormField label="Buchungstyp" name="type" required>
            <USelect v-model="draft.type" :items="typeOptions" class="w-full" size="lg" />
          </UFormField>
          <UFormField
            label="Datum"
            name="date"
            data-field="date"
            :error="field === 'date' ? issue : undefined"
            required
          >
            <UInput
              v-model="draft.date"
              type="date"
              min="1900-01-01"
              max="2100-12-31"
              required
              class="w-full"
              size="lg"
            />
          </UFormField>
          <UFormField
            v-if="requiresAsset"
            label="Wertpapier"
            name="asset"
            data-field="asset"
            :error="field === 'asset' ? issue : undefined"
            required
            class="manual-wide"
          >
            <USelectMenu
              value-key="value"
              :search-input="{ placeholder: 'Name, Symbol oder ISIN' }"
              v-model="draft.assetId"
              :items="assetOptions"
              placeholder="Wertpapier wählen"
              class="w-full"
              size="lg"
            />
          </UFormField>
          <UFormField label="Abrechnungswährung" required>
            <USelectMenu
              v-model="draft.currency"
              :items="currencies"
              class="w-full"
              size="lg"
              :disabled="saving"
              @update:model-value="draft.rate = ''"
            />
          </UFormField>
          <UFormField
            v-if="draft.currency !== baseCurrency"
            data-field="rate"
            :error="field === 'rate' ? issue : undefined"
            :label="`${baseCurrency} je 1 ${draft.currency}`"
            required
          >
            <UInput
              v-model="draft.rate"
              inputmode="decimal"
              placeholder="Abrechnungskurs"
              required
              class="w-full"
              size="lg"
            />
          </UFormField>
          <template v-if="isTrade">
            <UFormField
              label="Stückzahl"
              name="quantity"
              data-field="quantity"
              :error="field === 'quantity' ? issue : undefined"
              required
            >
              <UInput
                v-model="draft.quantity"
                inputmode="decimal"
                placeholder="z. B. 2,5"
                required
                class="w-full"
                size="lg"
              />
            </UFormField>
            <UFormField
              :label="`Kurs je Stück in ${draft.currency}`"
              name="price"
              data-field="price"
              :error="field === 'price' ? issue : undefined"
              required
            >
              <UInput
                v-model="draft.price"
                inputmode="decimal"
                placeholder="z. B. 126,50"
                required
                class="w-full"
                size="lg"
              />
            </UFormField>
            <UFormField
              :label="`Gebühr in ${draft.currency}`"
              name="fee"
              data-field="fee"
              :error="field === 'fee' ? issue : undefined"
            >
              <UInput v-model="draft.fee" inputmode="decimal" placeholder="0,00" class="w-full" size="lg" />
            </UFormField>
            <div class="manual-gross">
              <span>Bruttobetrag</span>
              <strong>{{ money(Number(gross), undefined, draft.currency) }}</strong>
            </div>
          </template>
          <UFormField
            v-else
            :label="`Betrag in ${draft.currency}`"
            name="amount"
            data-field="amount"
            :error="field === 'amount' ? issue : undefined"
            required
            class="manual-wide"
          >
            <UInput v-model="draft.amount" inputmode="decimal" placeholder="0,00" required class="w-full" size="lg" />
          </UFormField>
          <div
            v-if="preview"
            class="manual-wide flex flex-wrap justify-between gap-2 rounded-lg bg-primary/5 p-3 text-sm"
            role="status"
          >
            <span>Verrechnungskonto</span><strong class="tabular-nums wrap-anywhere">{{ preview }}</strong>
          </div>
          <UFormField label="Notiz" name="note" class="manual-wide">
            <UInput v-model="draft.note" maxlength="240" placeholder="Optional" class="w-full" size="lg" />
          </UFormField>
        </fieldset>
        <UAlert
          v-if="issue && !field"
          color="error"
          variant="subtle"
          icon="i-lucide-circle-alert"
          :description="issue"
          role="alert"
        />
      </form>
    </template>
    <template #footer>
      <div class="manual-actions">
        <UButton
          :label="uncertain ? 'Schließen' : 'Abbrechen'"
          color="neutral"
          variant="outline"
          :disabled="saving"
          @click="open = false"
        />
        <UButton
          :label="uncertain ? 'Erneut senden' : 'Buchung speichern'"
          type="submit"
          form="manual-transaction"
          icon="i-lucide-check"
          :loading="saving"
        />
      </div>
    </template>
  </UModal>
</template>

<style scoped>
.manual-form {
  display: grid;
  gap: 1rem;
}
.manual-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 1rem;
}
.manual-wide {
  grid-column: 1/-1;
}
.manual-gross {
  display: grid;
  align-content: center;
  gap: 0.12rem;
  padding: 0.45rem 0.7rem;
  border-radius: 0.5rem;
  background: var(--canvas);
  font-size: 0.875rem;
  color: var(--muted);
}
.manual-gross strong {
  overflow-wrap: anywhere;
  color: var(--ink);
  font-size: 1rem;
  font-variant-numeric: tabular-nums;
}
.manual-actions {
  display: flex;
  justify-content: flex-end;
  gap: 0.5rem;
  width: 100%;
}
@media (max-width: 450px) {
  .manual-actions {
    flex-wrap: wrap;
  }
  .manual-fields {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
