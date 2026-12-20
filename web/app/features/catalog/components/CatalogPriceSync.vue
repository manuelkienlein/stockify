<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { longDate } from '~/shared/utils/format'
import { sourceLabel, syncSource } from '~/features/catalog/utils/sync-source'
import type { InstrumentInput, Status } from '~/shared/api/generated/stockify'

const props = defineProps<{
  instrument: InstrumentInput
  status?: Status
  busy: boolean
  mappingChanged: boolean
}>()
const syncing = defineModel<boolean>('syncing', { required: true })
const emit = defineEmits<{ configure: [direct: boolean]; reportsUpdated: [] }>()
const apiBase = useApiBase()
const api = catalogClient(apiBase)
const { refreshBackend } = usePortfolio()
const feeds = useTemplateRef('feeds')
const splits = useTemplateRef('splits')
const manualPriceOpen = ref(false)
const direct = ref(false)
const source = computed(() => syncSource(!!props.status?.marketDataConfigured, direct.value))
const crypto = computed(() => props.instrument.kind === 'CRYPTO')
const credits = computed(() => (crypto.value ? 1 : 2) + (props.status?.fundamentalsEnabled ? 10 : 0))
const issue = ref('')
const message = ref('')
const hint = computed(() => {
  const status = props.status
  if (!status) return ''
  if (props.mappingChanged) return 'Speichere die geänderten Stammdaten vor dem Abruf.'
  if (source.value === 'MARKET_DATA') {
    return status.marketDataEligible ? '' : 'Für Market Data fehlt eine gültige ISIN oder ein Kryptokürzel.'
  }
  if (!status.eodhdConfigured) return 'Für den Direktabruf fehlt der EODHD-API-Token in Core.'
  return status.symbol ? '' : 'Hinterlege zuerst das EODHD-Symbol und die Kurswährung.'
})
watch([source, () => props.status], () => {
  issue.value = message.value = ''
})

async function syncPrices() {
  if (!props.status || props.busy || syncing.value || hint.value) return
  syncing.value = true
  issue.value = message.value = ''
  try {
    const result = await api('createInstrumentSyncRun', {
      path: { id: props.instrument.id },
      body: { source: source.value },
    })
    const details = []
    if (result.latestPriceDate) details.push('Letzter gelieferter Kurs vom ' + longDate(result.latestPriceDate))
    else if (!result.failure) details.push('Kein Kurs im abgefragten Zeitraum')
    if (result.pricesUpserted)
      details.push(result.pricesUpserted === 1 ? '1 Kurs gespeichert' : result.pricesUpserted + ' Kurse gespeichert')
    if (result.splitsUpserted)
      details.push(result.splitsUpserted === 1 ? '1 Split ergänzt' : result.splitsUpserted + ' Splits ergänzt')
    if (result.fundamentalsUpserted) {
      details.push(
        result.fundamentalsUpserted === 1
          ? '1 Bericht gespeichert'
          : result.fundamentalsUpserted + ' Berichte gespeichert',
      )
      emit('reportsUpdated')
    }
    if (!result.failure && !result.pricesUpserted && !result.splitsUpserted && !result.fundamentalsUpserted)
      details.push('Keine Änderungen')
    if (details.length) message.value = [sourceLabel(source.value, 'PRICES'), ...details].join(' · ')
    issue.value = result.failure?.message || ''
    await Promise.all([feeds.value?.refresh(), splits.value?.refresh(), refreshBackend()])
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    syncing.value = false
  }
}

defineExpose({ refresh: () => feeds.value?.refresh() })
</script>

<template>
  <div class="grid min-w-0 gap-4">
    <section class="surface grid min-w-0 gap-3 p-5" aria-labelledby="sync-title">
      <div class="surface-heading flex-wrap">
        <h2 id="sync-title">{{ crypto ? 'Kurse abrufen' : 'Kurse und Splits abrufen' }}</h2>
        <UButton
          type="button"
          variant="outline"
          color="neutral"
          icon="i-lucide-plus"
          :disabled="busy || syncing"
          @click="manualPriceOpen = true"
          >Kurs eintragen</UButton
        >
      </div>
      <template v-if="status">
        <div class="flex flex-wrap items-center gap-3">
          <div v-if="status.marketDataConfigured" class="choice-bar" role="group" aria-label="Abrufquelle">
            <button type="button" :aria-pressed="!direct" :disabled="busy || syncing" @click="direct = false">
              Market Data
            </button>
            <button type="button" :aria-pressed="direct" :disabled="busy || syncing" @click="direct = true">
              EODHD direkt
            </button>
          </div>
          <strong v-else class="text-sm">EODHD direkt</strong>
          <UButton
            type="button"
            icon="i-lucide-download"
            :loading="syncing"
            :disabled="busy || syncing || !!hint"
            @click="syncPrices"
          >
            {{ source === 'MARKET_DATA' ? 'Daten übernehmen' : 'Jetzt abrufen' }}
          </UButton>
        </div>
        <div class="flex flex-wrap items-center gap-x-3 gap-y-1 text-sm text-muted">
          <p v-if="hint">{{ hint }}</p>
          <p v-else-if="source === 'MARKET_DATA'">
            {{ crypto ? instrument.symbol : instrument.isin }} · Gespeicherte Daten übernehmen, ohne den Anbieter erneut
            abzufragen.
          </p>
          <p v-else>
            {{ status.symbol }} · {{ status.quoteCurrency }} · {{ credits }}
            {{ credits === 1 ? 'EODHD-Credit' : 'EODHD-Credits' }}
          </p>
          <span v-if="!hint && status.fundamentalsEnabled">Inklusive EODHD-Jahresberichte</span>
          <UButton
            v-if="source === 'DIRECT' || hint"
            type="button"
            variant="link"
            size="sm"
            :disabled="busy || syncing"
            @click="emit('configure', source === 'DIRECT')"
          >
            {{ source === 'DIRECT' ? 'EODHD-Zuordnung' : 'Stammdaten' }} bearbeiten
          </UButton>
        </div>
        <p v-if="message" role="status" class="text-sm">{{ message }}</p>
        <p v-if="issue" role="alert" class="text-sm text-error">{{ issue }}</p>
      </template>
      <ResearchManualPrice
        v-model:open="manualPriceOpen"
        :asset="instrument"
        :api-base="apiBase"
        @saved="feeds?.refresh()"
      />
    </section>
    <CatalogPriceFeeds ref="feeds" :id="instrument.id" />
    <CatalogSplits v-if="!crypto" ref="splits" :id="instrument.id" />
  </div>
</template>
