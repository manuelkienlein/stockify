<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import { priceRequest, priceTargets } from '~/features/catalog/utils/market-management'
import type { RemoteInstrument } from '~/shared/api/generated/stockify'
import { apiError } from '~/shared/api/http'

const props = defineProps<{ instrument: RemoteInstrument }>()
const emit = defineEmits<{ close: []; started: [id: number] }>()
const api = catalogClient(useApiBase())
const controller = new AbortController()
const loading = ref(true)
const busy = ref(false)
const issue = ref('')
const targets = shallowRef<ReturnType<typeof priceTargets>>([])
const symbol = ref('')
const request = computed(() => priceRequest(targets.value, symbol.value))

onBeforeUnmount(() => controller.abort())
onMounted(async () => {
  try {
    const listings = await api('listRemoteListings', { path: { id: props.instrument.id }, signal: controller.signal })
    targets.value = priceTargets(listings)
    if (targets.value.length === 1) symbol.value = targets.value[0]!.symbol
  } catch (e) {
    if (!controller.signal.aborted) issue.value = apiError(e)
  } finally {
    loading.value = false
  }
})

async function start() {
  if (busy.value || !request.value) return
  busy.value = true
  issue.value = ''
  try {
    const id = await api('startRemoteJob', { body: request.value })
    emit('started', id)
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <UModal
    open
    :close="!busy"
    :dismissible="!busy"
    title="Kursabruf starten"
    :description="instrument.name + ' · ' + instrument.key.replace(/^crypto:/, '')"
    @update:open="(open) => !open && !busy && emit('close')"
  >
    <template #body>
      <div class="grid gap-3 text-sm">
        <p v-if="loading" role="status">Kursquellen werden geladen …</p>
        <template v-else-if="targets.length">
          <fieldset class="grid gap-2" :disabled="busy">
            <legend class="mb-2 font-semibold">EODHD-Kursquelle</legend>
            <label
              v-for="target in targets"
              :key="target.symbol"
              class="flex items-center gap-3 rounded-lg border p-3 cursor-pointer"
              :class="symbol === target.symbol ? 'border-primary bg-primary/5' : 'border-default'"
            >
              <input v-model="symbol" type="radio" name="price-target" :value="target.symbol" class="accent-primary" />
              <strong>{{ target.symbol }}</strong>
              <span class="ml-auto text-muted">{{ target.exchange }} · {{ target.currency }}</span>
            </label>
          </fieldset>
          <p class="text-muted">
            Der Auftrag aktualisiert diese Kursreihe im gemeinsamen Dienst und kann EODHD-Credits verbrauchen. Stockify
            übernimmt die Daten beim nächsten Abgleich.
          </p>
        </template>
        <p v-else-if="!issue">
          Keine aktive EODHD-Kursquelle. Unter „Notierungen &amp; Feeds“ kannst du eine hinzufügen oder aktivieren.
        </p>
        <UAlert v-if="issue" color="error" :description="issue" role="alert" />
      </div>
    </template>
    <template #footer>
      <div class="flex justify-end gap-2 w-full">
        <UButton color="neutral" variant="outline" :disabled="busy" @click="emit('close')">Abbrechen</UButton>
        <UButton icon="i-lucide-play" :disabled="!request" :loading="busy" @click="start">Auftrag starten</UButton>
      </div>
    </template>
  </UModal>
</template>
