<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import { kinds } from '~/features/catalog/utils/market-selection'
import { apiError } from '~/shared/api/http'
import type {
  RemoteCurrency,
  RemoteOrganization,
  RemoteInstrument,
  NewOrganization,
  NewSecurity,
} from '~/shared/api/generated/stockify'

const props = defineProps<{
  item?: RemoteInstrument | RemoteOrganization
  security: boolean
  companies: RemoteOrganization[]
  currencies: RemoteCurrency[]
}>()
const emit = defineEmits<{ close: []; changed: [] }>()
const api = catalogClient(useApiBase())
const toast = useToast()
const id = ref(props.item?.id)
const selectedCompany = props.item && !('key' in props.item) ? props.item : undefined
const company = ref<NewOrganization>({
  name: selectedCompany?.name ?? '',
  countryCode: selectedCompany?.countryCode,
  secCik: selectedCompany?.secCik,
  industryName: selectedCompany?.industryName,
  website: selectedCompany?.website,
  description: selectedCompany?.description,
})
const instrument = ref<NewSecurity>({ name: '', kind: 'STOCK' })
const companyOptions = computed(() => props.companies.map((o) => ({ label: o.name, value: o.id })))
const kindOptions = Object.entries(kinds).map(([value, label]) => ({ value, label }))
const funds = ['FUND', 'ETF', 'BOND_ETF']
const fund = computed(() => funds.includes(instrument.value.kind))
const crypto = computed(() => instrument.value.kind === 'CRYPTO' && (!id.value || !instrument.value.isin))
const name = computed(() => (props.security ? instrument.value.name : company.value.name))
const title = computed(() =>
  props.security
    ? id.value
      ? 'Instrument bearbeiten'
      : 'Neues Instrument'
    : id.value
      ? 'Unternehmen bearbeiten'
      : 'Neues Unternehmen',
)
const tab = ref('details')
const visitedListings = ref(false)
watch(tab, (value) => {
  if (value === 'listings') visitedListings.value = true
})
const deleting = ref(false)
const includeFeeds = ref(false)
const busy = ref(false)
const issue = ref('')
const loading = ref(props.security && !!id.value)
const failed = ref(false)
const snapshot = () => JSON.stringify(props.security ? instrument.value : company.value)
let original = snapshot()
const controller = new AbortController()
async function load() {
  if (!props.security || !id.value) return
  loading.value = true
  failed.value = false
  issue.value = ''
  try {
    instrument.value = await api('getRemoteInstrument', { path: { id: id.value }, signal: controller.signal })
    original = snapshot()
  } catch (e) {
    failed.value = true
    issue.value = apiError(e)
  } finally {
    loading.value = false
  }
}
onMounted(load)
onBeforeUnmount(() => controller.abort())
function confirmRemoval() {
  includeFeeds.value = false
  deleting.value = true
  issue.value = ''
}
function close() {
  if (busy.value) return
  if (deleting.value) {
    deleting.value = false
    issue.value = ''
    return
  }
  if (snapshot() !== original && !window.confirm('Ungespeicherte Stammdaten verwerfen?')) return
  emit('close')
}
function securityInput() {
  const body = { ...instrument.value }
  if (crypto.value) {
    delete body.isin
    delete body.organizationId
    delete body.wkn
  } else delete body.assetCode
  if (body.countryCode) body.countryCode = body.countryCode.toUpperCase()
  if (body.sectorCode) body.sectorCode = body.sectorCode.toUpperCase()
  if (body.expenseRatioPct) body.expenseRatioPct = body.expenseRatioPct.replace(',', '.')
  if (!fund.value) {
    delete body.benchmark
    delete body.distribution
    delete body.replication
    delete body.expenseRatioPct
  }
  return body
}
async function submit() {
  if (busy.value || failed.value || loading.value) return
  busy.value = true
  issue.value = ''
  try {
    const path = id.value ? { id: id.value } : undefined
    if (deleting.value && path) {
      if (props.security) await api('deleteRemoteInstrument', { path, query: { includeFeeds: includeFeeds.value } })
      else await api('deleteRemoteOrganization', { path })
      toast.add({ title: 'Aus Market Data entfernt', color: 'success' })
    } else if (props.security) {
      const body = securityInput()
      if (!path) {
        id.value = await api('createRemoteInstrument', { body })
        instrument.value = body
        original = snapshot()
        tab.value = 'listings'
        emit('changed')
        toast.add({
          title: 'Instrument angelegt',
          description: 'Ergänze die Notierung und bei Bedarf einen Feed.',
          color: 'success',
        })
        return
      }
      await api('updateRemoteInstrument', { path, body })
    } else if (path) await api('updateRemoteOrganization', { path, body: company.value })
    else await api('createRemoteOrganization', { body: company.value })
    if (!deleting.value) toast.add({ title: 'Stammdaten gespeichert', color: 'success' })
    emit('changed')
    emit('close')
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
    :title="deleting ? (security ? 'Instrument entfernen' : 'Unternehmen entfernen') : title"
    :description="
      deleting
        ? 'Diese Aktion kann nicht rückgängig gemacht werden.'
        : 'Änderungen gelten für alle angeschlossenen Stockify-Instanzen.'
    "
    :close="!busy"
    :dismissible="!busy"
    :ui="{ content: 'sm:max-w-2xl' }"
    @update:open="!$event && close()"
  >
    <template #body>
      <div class="grid gap-4">
        <p v-if="loading" role="status" class="text-sm text-muted">Stammdaten werden geladen …</p>
        <template v-else-if="deleting">
          <p class="text-sm wrap-anywhere">
            <strong>{{ name }}</strong> aus Market Data entfernen? Lokale Bestände bleiben erhalten. Vorhandene Historie
            schützt vor dem Löschen.
          </p>
          <label v-if="security" class="inline-flex items-center gap-2 text-sm"
            ><input v-model="includeFeeds" type="checkbox" :disabled="busy" />Notierungen und Feeds mit entfernen</label
          >
        </template>
        <template v-else-if="!failed">
          <div v-if="security && id" class="flex flex-wrap gap-2 items-center justify-between">
            <div class="choice-bar" role="group" aria-label="Instrument bearbeiten">
              <button :disabled="busy" :aria-pressed="tab === 'details'" @click="tab = 'details'">Stammdaten</button>
              <button :disabled="busy" :aria-pressed="tab === 'listings'" @click="tab = 'listings'">
                Notierungen &amp; Feeds
              </button>
            </div>
            <span class="text-xs font-mono text-muted">{{ instrument.isin || instrument.assetCode }}</span>
          </div>
          <form v-show="tab === 'details'" id="market-details" @submit.prevent="submit">
            <fieldset :disabled="busy" class="fields">
              <template v-if="security">
                <UFormField label="Name" class="sm:col-span-2" required
                  ><UInput v-model.trim="instrument.name" required maxlength="200" autofocus
                /></UFormField>
                <UFormField label="Typ"
                  ><USelect v-model="instrument.kind" :items="kindOptions" :disabled="!!id || busy"
                /></UFormField>
                <UFormField v-if="crypto" label="Kryptokürzel" required
                  ><UInput
                    v-model.trim="instrument.assetCode"
                    placeholder="BTC"
                    required
                    :readonly="!!id"
                    pattern="[A-Z0-9][A-Z0-9.\-]{0,15}"
                /></UFormField>
                <UFormField v-else label="ISIN" required
                  ><UInput
                    v-model.trim="instrument.isin"
                    placeholder="US0378331005"
                    required
                    :readonly="!!id"
                    pattern="[A-Z]{2}[A-Z0-9]{9}[0-9]"
                /></UFormField>
                <UFormField label="Ticker"><UInput v-model.trim="instrument.ticker" placeholder="AAPL" /></UFormField>
                <UFormField v-if="!crypto" label="WKN"
                  ><UInput v-model.trim="instrument.wkn" pattern="[A-Z0-9]{6}" maxlength="6"
                /></UFormField>
                <UFormField v-if="!crypto" label="Unternehmen" class="sm:col-span-2">
                  <USelectMenu
                    v-model="instrument.organizationId"
                    :items="companyOptions"
                    value-key="value"
                    :virtualize="companies.length > 100"
                    placeholder="Kein Unternehmen"
                    clear
                  />
                </UFormField>
                <details class="sm:col-span-2 border-t border-default pt-3">
                  <summary class="text-sm cursor-pointer font-medium">
                    {{ fund ? 'Fondsdetails, Klassifizierung und Beschreibung' : 'Klassifizierung und Beschreibung' }}
                  </summary>
                  <div class="fields mt-3">
                    <UFormField label="Ländercode"
                      ><UInput
                        v-model.trim="instrument.countryCode"
                        placeholder="US"
                        maxlength="2"
                        pattern="[A-Za-z]{2}"
                    /></UFormField>
                    <UFormField label="Sektorcode"><UInput v-model.trim="instrument.sectorCode" /></UFormField>
                    <template v-if="fund">
                      <UFormField label="Benchmark"
                        ><UInput v-model.trim="instrument.benchmark" maxlength="200"
                      /></UFormField>
                      <UFormField label="Gesamtkostenquote (%)"
                        ><UInput v-model.trim="instrument.expenseRatioPct" placeholder="0.20" inputmode="decimal"
                      /></UFormField>
                      <UFormField label="Ertragsverwendung"
                        ><USelectMenu
                          v-model="instrument.distribution"
                          :items="[
                            { label: 'Thesaurierend', value: 'ACCUMULATING' },
                            { label: 'Ausschüttend', value: 'DISTRIBUTING' },
                          ]"
                          value-key="value"
                          placeholder="Keine Angabe"
                          clear
                      /></UFormField>
                      <UFormField label="Replikation"
                        ><UInput v-model.trim="instrument.replication" maxlength="100"
                      /></UFormField>
                    </template>
                    <UFormField label="Beschreibung" class="sm:col-span-2"
                      ><UTextarea v-model="instrument.description" :rows="2"
                    /></UFormField>
                  </div>
                </details>
              </template>
              <template v-else>
                <UFormField label="Name" class="sm:col-span-2" required
                  ><UInput v-model.trim="company.name" required maxlength="200" autofocus
                /></UFormField>
                <UFormField label="SEC-CIK"><UInput v-model.trim="company.secCik" pattern="[0-9]{1,10}" /></UFormField>
                <UFormField label="Ländercode"
                  ><UInput v-model.trim="company.countryCode" maxlength="2" pattern="[A-Z]{2}"
                /></UFormField>
                <UFormField label="Branche"><UInput v-model.trim="company.industryName" maxlength="100" /></UFormField>
                <UFormField label="Website"><UInput v-model.trim="company.website" type="url" /></UFormField>
                <UFormField label="Beschreibung" class="sm:col-span-2"
                  ><UTextarea v-model="company.description" :rows="3"
                /></UFormField>
              </template>
            </fieldset>
          </form>
          <MarketDataListings
            v-if="visitedListings && id"
            v-show="tab === 'listings'"
            v-model:busy="busy"
            :id="id"
            :name="name"
            :currencies="currencies"
            @changed="emit('changed')"
          />
        </template>
        <UAlert
          v-if="issue && (tab === 'details' || deleting)"
          color="error"
          variant="subtle"
          role="alert"
          :description="issue"
          :actions="failed ? [{ label: 'Erneut laden', onClick: load }] : []"
        />
      </div>
    </template>
    <template #footer>
      <div class="flex flex-wrap items-center gap-2 w-full">
        <UButton
          v-if="id && !deleting && tab === 'details' && !loading && !failed"
          color="error"
          variant="ghost"
          icon="i-lucide-trash-2"
          :disabled="busy"
          @click="confirmRemoval"
          >Entfernen</UButton
        >
        <UButton color="neutral" variant="outline" class="ml-auto" :disabled="busy" @click="close">{{
          deleting ? 'Zurück' : tab === 'listings' ? 'Schließen' : 'Abbrechen'
        }}</UButton>
        <UButton v-if="deleting" color="error" :loading="busy" @click="submit">Dauerhaft entfernen</UButton>
        <UButton
          v-else-if="tab === 'details' && !loading && !failed"
          type="submit"
          form="market-details"
          :loading="busy"
          :disabled="!name.trim() || (!!id && snapshot() === original)"
          >{{ id ? 'Speichern' : security ? 'Instrument anlegen' : 'Unternehmen anlegen' }}</UButton
        >
      </div>
    </template>
  </UModal>
</template>
<style scoped>
.fields {
  display: grid;
  gap: 1rem;
  grid-template-columns: minmax(0, 1fr);
}
@media (min-width: 640px) {
  .fields {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
.fields :deep([data-slot='root']) {
  width: 100%;
}
</style>
