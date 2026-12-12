<script setup lang="ts">
import { transactionLabels, type TransactionDraft } from '~/shared/domain/portfolio-data'
import { money } from '~/shared/utils/format'
import { apiError } from '~/shared/api/http'
import {
  tradeAmount,
  transactionDate,
  transactionDecimal,
  transactionNumber,
} from '~/features/transactions/utils/transaction-csv'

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
  assets.value.map((asset) => ({ label: `${asset.name} (${asset.symbol})`, value: asset.id })),
)
const today = () => new Date().toLocaleDateString('sv-SE')

const draft = reactive({
  type: 'buy' as ManualTransactionType,
  date: today(),
  assetId: '',
  quantity: '',
  price: '',
  currency: 'EUR',
  rate: '',
  amount: '',
  fee: '',
  note: '',
})
const issue = ref('')
const saving = ref(false)
const isTrade = computed(() => draft.type === 'buy' || draft.type === 'sell')
const requiresAsset = computed(() => isTrade.value || draft.type === 'dividend')
const gross = computed(() => {
  const quantity = transactionDecimal(draft.quantity)
  const price = transactionDecimal(draft.price)
  return quantity && price && Number(quantity) > 0 && Number(price) > 0 ? tradeAmount(quantity, price) : '0'
})

watch(
  open,
  (value) => {
    if (!value) return
    loadCatalog().catch(() => {
      issue.value = 'Der Instrumentenkatalog ist nicht verfügbar.'
    })
    loadCurrencies().catch(() => {
      issue.value = 'Währungsliste nicht verfügbar. EUR bleibt auswählbar.'
    })
    Object.assign(draft, {
      type: 'buy',
      date: today(),
      assetId: '',
      quantity: '',
      price: '',
      currency: 'EUR',
      rate: '',
      amount: '',
      fee: '',
      note: '',
    })
    issue.value = ''
  },
  { immediate: true },
)

async function save() {
  if (saving.value) return
  const date = transactionDate(draft.date)
  const exactAmount = isTrade.value ? gross.value : transactionDecimal(draft.amount)
  const amount = Number(exactAmount)
  const rate = transactionDecimal(draft.rate)
  if (draft.currency !== 'EUR' && (!rate || !(Number(rate) > 0))) {
    issue.value = 'Gib den Abrechnungskurs in EUR je Einheit ein.'
    return
  }
  const fee = isTrade.value ? transactionNumber(draft.fee || '0') : 0
  if (!date) {
    issue.value = 'Gib ein gültiges Buchungsdatum zwischen 1900 und 2100 an.'
    return
  }
  if (requiresAsset.value && !assets.value.some((asset) => asset.id === draft.assetId)) {
    issue.value = assetOptions.value.length
      ? 'Wähle ein Wertpapier aus dem Katalog.'
      : 'Importiere zuerst einen Export mit dem gewünschten Wertpapier.'
    return
  }
  if (!amount || !Number.isFinite(amount) || amount <= 0 || fee === undefined || fee < 0) {
    issue.value = isTrade.value
      ? 'Stückzahl und Kurs müssen positiv sein. Die Gebühr darf nicht negativ sein.'
      : 'Gib einen positiven Betrag an.'
    return
  }

  saving.value = true
  issue.value = ''
  try {
    const type = draft.type
    const result = await addTransactions([
      {
        type,
        date,
        assetId: requiresAsset.value ? draft.assetId : undefined,
        quantity: isTrade.value ? transactionNumber(draft.quantity) : undefined,
        price: isTrade.value ? transactionNumber(draft.price) : undefined,
        amount,
        fee,
        exactAmounts: {
          amount: exactAmount!,
          fee: isTrade.value ? transactionDecimal(draft.fee || '0')! : '0',
          quantity: isTrade.value ? transactionDecimal(draft.quantity) : undefined,
          unitPrice: isTrade.value ? transactionDecimal(draft.price) : undefined,
        },
        foreign: draft.currency === 'EUR' ? undefined : { currency: draft.currency, eurPerUnit: rate! },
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
      description: `${transactionLabels[type]} · ${money(amount, 2, draft.currency)}`,
      color: 'success',
      icon: 'i-lucide-circle-check',
    })
    open.value = false
  } catch (error) {
    issue.value = apiError(error)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <UModal
    v-model:open="open"
    title="Transaktion erfassen"
    description="Beträge und Gebühren werden in derselben Währung erfasst. Das Depot rechnet in EUR."
    :dismissible="!saving"
    :close="!saving"
    :ui="{ content: 'sm:max-w-lg' }"
  >
    <template #body>
      <form id="manual-transaction" class="manual-form" @submit.prevent="save">
        <div class="manual-fields">
          <UFormField label="Buchungstyp" name="type" required>
            <USelect v-model="draft.type" :items="typeOptions" class="w-full" size="lg" />
          </UFormField>
          <UFormField label="Datum" name="date" required>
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
          <UFormField v-if="requiresAsset" label="Wertpapier" name="asset" required class="manual-wide">
            <USelect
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
          <UFormField v-if="draft.currency !== 'EUR'" :label="`EUR je 1 ${draft.currency}`" required>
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
            <UFormField label="Stückzahl" name="quantity" required>
              <UInput
                v-model="draft.quantity"
                inputmode="decimal"
                placeholder="z. B. 2,5"
                required
                class="w-full"
                size="lg"
              />
            </UFormField>
            <UFormField :label="`Kurs je Stück in ${draft.currency}`" name="price" required>
              <UInput
                v-model="draft.price"
                inputmode="decimal"
                placeholder="z. B. 126,50"
                required
                class="w-full"
                size="lg"
              />
            </UFormField>
            <UFormField :label="`Gebühr in ${draft.currency}`" name="fee">
              <UInput v-model="draft.fee" inputmode="decimal" placeholder="0,00" class="w-full" size="lg" />
            </UFormField>
            <div class="manual-gross">
              <span>Bruttobetrag</span>
              <strong>{{ money(Number(gross), 2, draft.currency) }}</strong>
            </div>
          </template>
          <UFormField v-else :label="`Betrag in ${draft.currency}`" name="amount" required class="manual-wide">
            <UInput v-model="draft.amount" inputmode="decimal" placeholder="0,00" required class="w-full" size="lg" />
          </UFormField>
          <UFormField label="Notiz" name="note" class="manual-wide">
            <UInput v-model="draft.note" maxlength="240" placeholder="Optional" class="w-full" size="lg" />
          </UFormField>
        </div>
        <UAlert
          v-if="issue"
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
        <UButton label="Abbrechen" color="neutral" variant="outline" :disabled="saving" @click="open = false" />
        <UButton
          label="Buchung speichern"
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
  .manual-fields {
    grid-template-columns: 1fr;
  }
}
</style>
