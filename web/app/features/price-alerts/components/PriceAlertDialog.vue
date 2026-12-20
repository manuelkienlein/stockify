<script setup lang="ts">
import type { PriceAlert, PriceAlertQuote, PriceAlertRule } from '~/shared/api/generated/stockify'
import { createApiClient } from '~/shared/api/http'
import { authErrorStatus } from '~/features/auth/composables/useAuth'
import { alertPreview, alertRules, priceText, thresholdInput } from '../utils/rules'
import { longDate } from '~/shared/utils/format'
import { pagePaths } from '~/shared/utils/page-paths'

const props = defineProps<{ existing?: PriceAlert; instrumentId?: string; preferredCurrency?: string }>()
const emit = defineEmits<{ close: []; saved: [alert: PriceAlert] }>()
const { catalogAssets } = usePortfolio()
const api = createApiClient(useApiBase())
const auth = useAuth()
const toast = useToast()
const { refreshCount } = useNotificationCount()
const editing = !!props.existing && !props.existing.triggeredAt
const selected = ref(props.existing?.instrumentId ?? props.instrumentId)
const instruments = computed(() =>
  catalogAssets.value.map((asset) => ({
    value: asset.id,
    label: [asset.name, asset.symbol, asset.isin].filter(Boolean).join(' · '),
  })),
)
const instrument = computed(() => catalogAssets.value.find((asset) => asset.id === selected.value))
const rules = Object.entries(alertRules).map(([value, item]) => ({ value, ...item }))
const rule = ref<PriceAlertRule>(props.existing?.rule ?? 'AT_OR_ABOVE')
const drawdown = computed(() => rule.value === 'DRAWDOWN')
const amount = ref(props.existing?.threshold.replace('.', ',') ?? '')
const threshold = computed(() => thresholdInput(amount.value, rule.value))
const quotes = shallowRef<PriceAlertQuote[]>([])
const currency = ref('')
const quote = computed(() => quotes.value.find((q) => q.currency === currency.value))
const preview = computed(() =>
  quote.value && threshold.value ? alertPreview(quote.value, rule.value, threshold.value) : null,
)
const busy = ref(false)
const loading = ref(false)
const failed = ref(false)
const retry = ref(0)
const issue = ref('')

watch(drawdown, (percentage) => {
  amount.value = percentage ? '15' : ''
})
watch(
  [selected, retry],
  async ([id], previous, onCleanup) => {
    quotes.value = []
    currency.value = ''
    failed.value = false
    issue.value = ''
    if (previous[0] && previous[0] !== id && !drawdown.value) amount.value = ''
    if (!id) {
      loading.value = false
      return
    }
    const controller = new AbortController()
    onCleanup(() => controller.abort())
    loading.value = true
    try {
      const data = await api('listPriceAlertQuotes', { query: { instrumentId: id }, signal: controller.signal })
      if (controller.signal.aborted) return
      quotes.value = data
      const preferred = props.preferredCurrency ?? instrument.value?.priceCurrency
      if (props.existing && !data.some((q) => q.currency === props.existing?.quote.currency)) {
        issue.value = 'Die bisherige Kurswährung ist nicht mehr verfügbar. Prüfe die neue Währung und den Zielkurs.'
        if (!drawdown.value) amount.value = ''
      }
      currency.value =
        data.find((q) => q.currency === props.existing?.quote.currency)?.currency ??
        data.find((q) => q.currency === preferred && q.date)?.currency ??
        data[0]?.currency ??
        ''
    } catch (error) {
      if (controller.signal.aborted) return
      if (authErrorStatus(error) === 401) return auth.invalidate()
      failed.value = true
    } finally {
      if (!controller.signal.aborted) loading.value = false
    }
  },
  { immediate: true },
)

async function save() {
  if (busy.value || !selected.value || !threshold.value || !quote.value) return
  issue.value = ''
  busy.value = true
  const body = { instrumentId: selected.value, currency: currency.value, rule: rule.value, threshold: threshold.value }
  try {
    const result =
      editing && props.existing
        ? await api('replacePriceAlert', { path: { alertId: props.existing.id }, body })
        : await api('createPriceAlert', { body })
    if (result.triggeredAt) void refreshCount()
    toast.add({
      title: result.triggeredAt ? 'Kursalarm ausgelöst' : 'Kursalarm gespeichert',
      description: result.triggeredAt
        ? 'Die Nachricht liegt in deinem Postfach.'
        : 'Du findest ihn unter „Kursalarme“.',
      color: 'success',
    })
    emit('saved', result)
  } catch (error) {
    const status = authErrorStatus(error)
    if (status === 401) return auth.invalidate()
    if (status === 409) issue.value = 'Der Alarm wurde inzwischen ausgelöst. Lade die Liste neu.'
    else if (status === 404) issue.value = 'Alarm oder Wertpapier nicht mehr verfügbar.'
    else issue.value = 'Der Kursalarm konnte nicht gespeichert werden. Bitte prüfe deine Eingaben.'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <UModal
    open
    :title="editing ? 'Kursalarm bearbeiten' : 'Kursalarm anlegen'"
    :close="!busy"
    :dismissible="!busy"
    @update:open="!$event && emit('close')"
  >
    <template #body>
      <form class="grid min-w-0 gap-4" @submit.prevent="save">
        <p v-if="instrumentId || existing" class="font-semibold wrap-anywhere">
          {{ instrument?.name ?? existing?.name }} · {{ instrument?.symbol ?? existing?.symbol }}
        </p>
        <UFormField v-else label="Wertpapier" name="instrument">
          <USelectMenu
            v-model="selected"
            :items="instruments"
            value-key="value"
            class="w-full"
            placeholder="Wertpapier wählen"
            :search-input="{ placeholder: 'Name, Symbol oder ISIN' }"
            :disabled="busy"
          />
        </UFormField>
        <p v-if="loading" role="status" class="text-sm text-muted">Kurse werden geladen …</p>
        <div v-else-if="failed" role="alert" class="text-sm">
          Kurse konnten nicht geladen werden. <UButton variant="link" @click="retry++">Erneut versuchen</UButton>
        </div>
        <div v-else-if="quotes.length" class="rounded-lg bg-elevated/60 p-3 text-sm">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div v-if="quote?.close && quote.date">
              <p class="text-xs text-muted">Schlusskurs vom {{ longDate(quote.date) }}</p>
              <strong class="tabular-nums">{{ priceText(quote.close, currency) }}</strong>
            </div>
            <span v-else>Wartet auf den ersten Kurs in {{ currency }}.</span>
            <USelect
              v-if="quotes.length > 1"
              v-model="currency"
              :items="quotes.map((q) => q.currency)"
              aria-label="Kurswährung"
              :disabled="busy"
              @update:model-value="!drawdown && (amount = '')"
            />
          </div>
          <p v-if="drawdown && quote?.peak" class="mt-1 text-muted">
            52-Wochen-Hoch · {{ priceText(quote.peak, currency) }}
          </p>
        </div>
        <UFormField label="Bedingung" name="rule">
          <USelect v-model="rule" :items="rules" class="w-full" :disabled="busy" />
        </UFormField>
        <UFormField
          :label="drawdown ? 'Rückgang in Prozent' : 'Zielkurs'"
          name="threshold"
          :error="
            amount && !threshold
              ? drawdown
                ? 'Gib einen Wert über 0 und unter 100 ein.'
                : 'Gib einen positiven Kurs ohne Tausendertrennzeichen ein.'
              : undefined
          "
        >
          <UInput
            v-model="amount"
            type="text"
            inputmode="decimal"
            placeholder="0,00"
            maxlength="39"
            required
            class="w-full"
            :disabled="busy"
          >
            <template #trailing
              ><span class="text-sm text-muted">{{ drawdown ? '%' : currency }}</span></template
            >
          </UInput>
        </UFormField>
        <p v-if="drawdown" class="text-sm text-muted">
          Der höchste Schlusskurs der letzten 52 Wochen bestimmt die Schwelle.
          <template v-if="preview"
            >Aktuell löst der Alarm bei <strong>{{ priceText(preview.target, currency) }}</strong> oder weniger
            aus.</template
          >
        </p>
        <UAlert
          v-if="preview?.triggered"
          color="warning"
          variant="subtle"
          icon="i-lucide-bell-ring"
          title="Bedingung bereits erfüllt"
          description="Beim Speichern erhältst du sofort eine Nachricht. Danach ist dieser Alarm beendet."
        />
        <p v-else class="text-sm text-muted">
          Du erhältst einmalig eine Nachricht im Postfach, sobald ein gespeicherter Schlusskurs die Bedingung erfüllt.
        </p>
        <UAlert v-if="issue" color="error" role="alert" :description="issue" />
        <div class="flex flex-wrap justify-end gap-2">
          <UButton v-if="instrumentId" class="mr-auto" variant="link" :to="pagePaths.priceAlerts" :disabled="busy"
            >Alle Kursalarme</UButton
          >
          <UButton type="button" color="neutral" variant="outline" :disabled="busy" @click="emit('close')"
            >Abbrechen</UButton
          >
          <UButton type="submit" :loading="busy" icon="i-lucide-bell" :disabled="!quote || !threshold">{{
            editing ? 'Speichern' : 'Alarm anlegen'
          }}</UButton>
        </div>
      </form>
    </template>
  </UModal>
</template>
