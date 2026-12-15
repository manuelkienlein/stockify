<script setup lang="ts">
import { longDate } from '~/shared/utils/format'
import type { Asset } from '~/shared/domain/portfolio-data'
import { instrumentApi } from '~/features/catalog/api/instruments'
import { transactionDate, transactionDecimal } from '~/features/transactions/utils/transaction-csv'

const { baseCurrency, money } = usePortfolioCurrency()

const props = defineProps<{ asset: Pick<Asset, 'id' | 'name'>; apiBase: string }>()
const emit = defineEmits<{ saved: [] }>()
const open = defineModel<boolean>('open', { required: true })
const toast = useToast()
const today = () => new Date().toLocaleDateString('sv-SE')
const draft = reactive({ date: '', time: '', currency: baseCurrency.value, price: '' })
const saving = ref(false)
const issue = ref('')
const timeZone = Intl.DateTimeFormat().resolvedOptions().timeZone

function localClockTime(date: Date) {
  return [date.getHours(), date.getMinutes()].map((part) => String(part).padStart(2, '0')).join(':')
}

watch(
  open,
  (shown) => {
    if (!shown) return
    const now = new Date()
    Object.assign(draft, {
      date: now.toLocaleDateString('sv-SE'),
      time: localClockTime(now),
      currency: baseCurrency.value,
      price: '',
    })
    issue.value = ''
  },
  { immediate: true },
)

function localTimestamp(date: string, time: string) {
  if (!/^\d{2}:\d{2}$/.test(time)) return undefined
  const timestamp = new Date(`${date}T${time}:00`)
  if (!Number.isFinite(timestamp.valueOf()) || timestamp.toLocaleDateString('sv-SE') !== date) return undefined
  if (localClockTime(timestamp) !== time || timestamp.getTime() > Date.now()) return undefined
  const offset = -timestamp.getTimezoneOffset()
  const absolute = Math.abs(offset)
  const hours = String(Math.floor(absolute / 60)).padStart(2, '0')
  const minutes = String(absolute % 60).padStart(2, '0')
  return `${date}T${time}:00${offset < 0 ? '-' : '+'}${hours}:${minutes}`
}

async function save() {
  if (saving.value || !props.apiBase) return
  issue.value = ''
  const date = transactionDate(draft.date)
  const price = transactionDecimal(draft.price)
  const currency = draft.currency.trim().toUpperCase()
  if (!date || date > today()) {
    issue.value = 'Wähle ein gültiges Datum bis heute.'
    return
  }
  if (!price || !Number.isFinite(Number(price)) || Number(price) <= 0) {
    issue.value = 'Gib einen positiven Kurs ein.'
    return
  }
  if (!/^[A-Z]{3}$/.test(currency)) {
    issue.value = 'Gib einen dreistelligen Währungscode ein, zum Beispiel EUR oder USD.'
    return
  }
  const recordedAt = draft.time ? localTimestamp(date, draft.time) : undefined
  if (draft.time && !recordedAt) {
    issue.value = 'Wähle eine gültige Uhrzeit, die bereits vergangen ist.'
    return
  }

  saving.value = true
  try {
    await instrumentApi(props.apiBase).saveManualPrice(props.asset.id, currency, { date, close: price, recordedAt })
    open.value = false
    emit('saved')
    toast.add({
      title: 'Kurs gespeichert',
      description: `${longDate(date)} · ${money(Number(price), Number(price) < 0.01 ? 6 : 2, currency)}`,
      color: 'success',
    })
  } catch (error) {
    const problem = error as { data?: { detail?: string } } | undefined
    issue.value =
      problem?.data?.detail ||
      'Der Kurs konnte nicht gespeichert werden. Prüfe die Eingaben und die Verbindung zum Backend.'
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <UModal
    v-model:open="open"
    title="Kurs manuell eintragen"
    :description="asset.name"
    :close="!saving"
    :dismissible="!saving"
  >
    <template #body>
      <form id="manual-market-price" class="price-form" @submit.prevent="save">
        <div class="price-fields">
          <UFormField label="Datum" name="date" required>
            <UInput v-model="draft.date" type="date" min="1900-01-01" :max="today()" required class="w-full" />
          </UFormField>
          <UFormField label="Uhrzeit" name="time" :hint="timeZone">
            <UInput v-model="draft.time" type="time" class="w-full" />
          </UFormField>
          <UFormField label="Kurs je Stück" name="price" required>
            <UInput
              v-model="draft.price"
              inputmode="decimal"
              placeholder="z. B. 126,50"
              autofocus
              required
              class="w-full"
            />
          </UFormField>
          <UFormField label="Währung" name="currency" required>
            <UInput v-model="draft.currency" maxlength="3" class="w-full uppercase" required />
          </UFormField>
        </div>
        <p class="price-help">
          Dieser Kurs gilt für alle Benutzer. Pro Datum und Währung gilt der zuletzt gespeicherte manuelle Kurs. Die
          Depotbewertung erfolgt in {{ baseCurrency }}.
        </p>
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
      <div class="price-actions">
        <UButton label="Abbrechen" color="neutral" variant="outline" :disabled="saving" @click="open = false" />
        <UButton
          label="Kurs speichern"
          icon="i-lucide-check"
          type="submit"
          form="manual-market-price"
          :loading="saving"
        />
      </div>
    </template>
  </UModal>
</template>

<style scoped>
.price-form {
  display: grid;
  gap: 0.85rem;
}
.price-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0.75rem;
}
.price-help {
  color: var(--muted);
  font-size: 0.82rem;
}
.price-actions {
  width: 100%;
  display: flex;
  justify-content: flex-end;
  gap: 0.5rem;
}
@media (max-width: 430px) {
  .price-fields {
    grid-template-columns: 1fr;
  }
}
</style>
