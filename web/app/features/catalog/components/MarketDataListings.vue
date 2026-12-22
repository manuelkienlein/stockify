<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import type { RemoteCurrency, RemoteListing } from '~/shared/api/generated/stockify'

const props = defineProps<{ id: number; name: string; currencies: RemoteCurrency[] }>()
const emit = defineEmits<{ changed: [] }>()
const busy = defineModel<boolean>('busy', { required: true })
const api = catalogClient(useApiBase())
const toast = useToast()
const items = shallowRef<RemoteListing[]>([])
const loading = ref(true)
const issue = ref('')
const draft = ref<{ symbol: string; currency: string; exchange: string }>()
const feed = ref<{ id: number; symbol: string; interval: string; editing: boolean }>()
const intervals = [
  { label: 'Manuell', value: 'MANUAL' },
  { label: 'Täglich', value: 'DAILY' },
  { label: 'Wöchentlich', value: 'WEEKLY' },
  { label: 'Monatlich', value: 'MONTHLY' },
  { label: 'Pausiert', value: 'DISABLED' },
]
const controller = new AbortController()
onBeforeUnmount(() => controller.abort())
function newListing() {
  feed.value = undefined
  draft.value = { symbol: '', exchange: '', currency: 'EUR' }
}
async function load() {
  loading.value = true
  issue.value = ''
  try {
    items.value = await api('listRemoteListings', { path: { id: props.id }, signal: controller.signal })
    if (!items.value.length) newListing()
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    loading.value = false
  }
}
onMounted(load)
async function change(action: () => Promise<unknown>, message: string) {
  if (busy.value || loading.value) return
  busy.value = true
  issue.value = ''
  try {
    await action()
    draft.value = undefined
    feed.value = undefined
    toast.add({ title: message, color: 'success' })
    emit('changed')
    await load()
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    busy.value = false
  }
}
function saveListing() {
  const item = draft.value
  if (!item) return
  void change(
    () =>
      api('createRemoteListing', {
        body: {
          instrumentId: props.id,
          symbol: item.symbol.toUpperCase(),
          exchange: item.exchange.toUpperCase(),
          currency: item.currency,
        },
      }),
    'Notierung hinzugefügt',
  )
}
function editFeed(id: number, symbol = '', interval = 'MANUAL') {
  draft.value = undefined
  feed.value = { id, symbol, interval, editing: !!symbol }
}
function saveFeed() {
  const item = feed.value
  if (!item) return
  void change(
    () =>
      api('saveRemoteFeed', {
        path: { id: item.id, symbol: item.symbol.toUpperCase() },
        body: { interval: item.interval },
      }),
    'Feed gespeichert',
  )
}
function removeListing(item: RemoteListing) {
  if (
    window.confirm('Notierung ' + item.symbol + ' (' + item.exchange + ') und ihre Feeds für alle Instanzen entfernen?')
  )
    void change(() => api('deleteRemoteListing', { path: { id: item.id } }), 'Notierung entfernt')
}
function removeFeed(id: number, symbol: string) {
  if (window.confirm('Feed ' + symbol + ' für alle Instanzen entfernen?'))
    void change(() => api('deleteRemoteFeed', { path: { id, symbol } }), 'Feed entfernt')
}
</script>
<template>
  <fieldset :disabled="busy || loading" class="grid gap-3 min-w-0">
    <div class="flex flex-wrap gap-2 justify-between items-center">
      <strong class="text-sm wrap-anywhere">{{ name }}</strong>
      <UButton v-if="!draft && !loading" size="sm" icon="i-lucide-plus" variant="soft" @click="newListing"
        >Notierung</UButton
      >
    </div>
    <UAlert
      v-if="issue"
      color="error"
      variant="subtle"
      role="alert"
      :description="issue"
      :actions="[{ label: 'Neu laden', onClick: load }]"
    />
    <p v-if="loading" role="status" class="text-sm text-muted">Notierungen werden geladen …</p>
    <form
      v-if="draft"
      class="grid grid-cols-2 sm:grid-cols-3 gap-3 rounded-lg bg-elevated p-3"
      @submit.prevent="saveListing"
    >
      <UFormField label="Symbol"
        ><UInput v-model.trim="draft.symbol" required class="w-full" autofocus placeholder="AAPL"
      /></UFormField>
      <UFormField label="Handelsplatz (MIC)"
        ><UInput v-model.trim="draft.exchange" required class="w-full" minlength="4" maxlength="4" placeholder="XNAS"
      /></UFormField>
      <UFormField label="Währung"
        ><USelectMenu v-model="draft.currency" :items="currencies.map((c) => c.code)" class="w-full" required
      /></UFormField>
      <div class="col-span-full flex justify-end gap-2">
        <UButton size="sm" variant="ghost" color="neutral" @click="draft = undefined">Abbrechen</UButton>
        <UButton size="sm" type="submit" :loading="busy">Notierung hinzufügen</UButton>
      </div>
    </form>
    <div v-for="item in items" :key="item.id" class="border border-default rounded-lg overflow-hidden text-sm">
      <div class="flex gap-2 items-center bg-elevated px-3 py-2 flex-wrap">
        <strong>{{ item.symbol }}</strong
        ><span class="text-muted">{{ item.exchange }} · {{ item.currency }}</span>
        <UButton
          size="xs"
          icon="i-lucide-plus"
          class="ml-auto"
          variant="outline"
          color="neutral"
          @click="editFeed(item.id)"
          >Feed</UButton
        >
        <UButton
          size="xs"
          variant="ghost"
          color="error"
          icon="i-lucide-trash-2"
          :aria-label="item.symbol + ' auf ' + item.exchange + ' entfernen'"
          @click="removeListing(item)"
        />
      </div>
      <div
        v-for="source in item.feeds"
        :key="source.provider + source.providerSymbol"
        class="flex gap-2 items-center flex-wrap px-3 py-2 border-t border-default"
      >
        <span>{{ source.provider }} {{ source.providerSymbol }}</span>
        <span class="text-xs text-muted mr-auto">{{
          intervals.find((i) => i.value === source.interval)?.label || source.interval
        }}</span>
        <template v-if="source.provider === 'EODHD' && source.providerSymbol">
          <UButton
            variant="ghost"
            size="xs"
            color="neutral"
            icon="i-lucide-pencil"
            :aria-label="source.providerSymbol + ' bearbeiten'"
            @click="editFeed(item.id, source.providerSymbol, source.interval)"
          />
          <UButton
            variant="ghost"
            size="xs"
            color="error"
            icon="i-lucide-trash-2"
            :aria-label="source.providerSymbol + ' entfernen'"
            @click="removeFeed(item.id, source.providerSymbol)"
          />
        </template>
      </div>
      <p v-if="!item.feeds.length && feed?.id !== item.id" class="px-3 py-2 text-muted">Kein Feed eingerichtet</p>
      <form v-if="feed && feed.id === item.id" class="p-3 flex flex-wrap items-end gap-2" @submit.prevent="saveFeed">
        <UFormField label="EODHD-Symbol"
          ><UInput v-model.trim="feed.symbol" placeholder="AAPL.US" :readonly="feed.editing" class="w-36" required
        /></UFormField>
        <UFormField label="Intervall"><USelect v-model="feed.interval" :items="intervals" /></UFormField>
        <UButton class="ml-auto" color="neutral" variant="ghost" size="sm" @click="feed = undefined">Abbrechen</UButton>
        <UButton type="submit" size="sm" :loading="busy">Feed speichern</UButton>
      </form>
    </div>
  </fieldset>
</template>
