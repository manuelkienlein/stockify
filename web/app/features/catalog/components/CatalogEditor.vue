<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { blankProfile, catalogClient } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { choices } from '~/features/catalog/utils/catalog-options'
import { longDate } from '~/shared/utils/format'
import { sourceLabel } from '~/features/catalog/utils/sync-source'
import type { Organization, References, Status, SyncSource } from '~/shared/api/generated/stockify'

const props = defineProps<{ id?: string }>()
const apiBase = useApiBase()
const { refreshBackend } = usePortfolio()
const api = catalogClient(apiBase)
const profile = ref(blankProfile())
const route = useRoute()
const fromMapping = !props.id && route.query.from === 'mapping'
if (fromMapping) {
  if (typeof route.query.isin === 'string') profile.value.instrument.isin = route.query.isin.slice(0, 12)
  if (typeof route.query.name === 'string') profile.value.instrument.name = route.query.name.slice(0, 200)
}
const savedCik = ref<string | null>(null)
const issuerChoice = ref('none')
let issuerBaseline = ''
function issuerSnapshot() {
  const { issuer, industry, issuerCountry, secCik, companyDescription } = profile.value
  return JSON.stringify([issuer, industry, issuerCountry, secCik, companyDescription])
}
const savedIssuer = ref<string | null>(null)
const linkingIssuer = computed(() => !!profile.value.issuerId && savedIssuer.value !== profile.value.issuerId)

const organizations = ref<Organization[]>([])
function selectIssuer(event: Event) {
  const select = event.target as HTMLSelectElement
  const match = organizations.value.find((item) => item.id === select.value)
  if (
    issuerSnapshot() !== issuerBaseline &&
    !window.confirm('Ungespeicherte Angaben zur Gesellschaft gehen beim Wechsel verloren. Änderungen verwerfen?')
  ) {
    select.value = issuerChoice.value
    return
  }
  issuerChoice.value = select.value
  profile.value.issuerId = match?.id ?? null
  profile.value.secCik = match?.secCik ?? ''
  Object.assign(profile.value, {
    issuer: match?.name ?? '',
    industry: match?.industry ?? '',
    issuerCountry: match?.country ?? '',
    companyDescription: match?.description ?? '',
  })
  issuerBaseline = issuerSnapshot()
}
const priceFeeds = useTemplateRef('priceFeeds')
const reports = useTemplateRef('reports')
const syncStatus = shallowRef<Status>()
const syncSource = ref<SyncSource>('MARKET_DATA')
const syncing = ref(false)
const syncIssue = ref('')
const syncMessage = ref('')
const savedMapping = ref('')
function mappingSnapshot() {
  const { instrument, providerSymbol, quoteCurrency, syncFundamentals } = profile.value
  return JSON.stringify([
    instrument.kind,
    instrument.isin,
    instrument.symbol,
    providerSymbol,
    quoteCurrency,
    syncFundamentals,
  ])
}
const syncHint = computed(() => {
  const status = syncStatus.value
  if (!status) return 'Abrufquellen werden geladen …'
  if (savedMapping.value !== mappingSnapshot()) return 'Speichere die geänderte Zuordnung vor dem Abruf.'
  if (syncSource.value === 'MARKET_DATA') {
    return status.marketDataEligible ? '' : 'Für Market Data fehlt eine gültige ISIN oder ein Kryptokürzel.'
  }
  if (!status.eodhdConfigured) return 'Für den Direktabruf fehlt der EODHD-API-Token in Core.'
  return status.symbol ? '' : 'Speichere zuerst das EODHD-Anbietersymbol und die Kurswährung.'
})
watch(syncSource, () => {
  syncIssue.value = syncMessage.value = ''
})

async function loadSyncStatus() {
  if (!props.id) return
  syncIssue.value = syncMessage.value = ''
  syncStatus.value = undefined
  try {
    const status = await api('getInstrumentSyncStatus', { path: { id: props.id } })
    syncStatus.value = status
    syncSource.value = status.marketDataConfigured ? 'MARKET_DATA' : 'DIRECT'
  } catch (e) {
    syncIssue.value = apiError(e)
  }
}

async function syncPrices() {
  if (!props.id || busy.value || syncing.value || syncHint.value) return
  syncing.value = true
  syncIssue.value = syncMessage.value = ''
  const source = syncSource.value
  try {
    const result = await api('createInstrumentSyncRun', { path: { id: props.id }, body: { source } })
    const date = result.latestPriceDate
    const details = [
      date ? 'Letzter gelieferter Kurs vom ' + longDate(date) + '.' : 'Kein Kurs im abgefragten Zeitraum.',
    ]
    if (result.pricesUpserted)
      details.push(result.pricesUpserted === 1 ? '1 Kurs gespeichert.' : result.pricesUpserted + ' Kurse gespeichert.')
    else if (date) details.push('Keine Kursänderung.')
    if (result.splitsUpserted)
      details.push(result.splitsUpserted === 1 ? '1 Split ergänzt.' : result.splitsUpserted + ' Splits ergänzt.')
    if (result.fundamentalsUpserted)
      details.push(
        result.fundamentalsUpserted === 1
          ? '1 Bericht gespeichert.'
          : result.fundamentalsUpserted + ' Berichte gespeichert.',
      )
    syncMessage.value = sourceLabel(source, 'PRICES') + ' · ' + details.join(' ')
    syncIssue.value = result.failure?.message || ''
    await Promise.all([
      priceFeeds.value?.refresh(),
      refreshBackend(),
      result.fundamentalsUpserted && reports.value?.refresh(),
    ])
  } catch (e) {
    syncIssue.value = apiError(e)
  } finally {
    syncing.value = false
  }
}
const manualPriceOpen = ref(false)
const loading = ref(false)
const issuerError = ref('')
const ready = ref(false)
const busy = ref(false)
const issue = ref('')
const saved = ref('')
const fund = computed(() => ['FUND', 'ETF', 'BOND_ETF'].includes(profile.value.instrument.kind))
const references = ref<References>({ currencies: [], countries: [], sectors: [], industries: [] })
const currencies = computed(() =>
  choices([
    ...references.value.currencies.map((c) => c.code),
    profile.value.instrument.currency,
    profile.value.quoteCurrency,
  ]),
)
const currencyNames = computed(() => new Map(references.value.currencies.map((c) => [c.code, c.name])))
const countries = computed(() =>
  choices([
    ...references.value.countries.map((c) => c.name),
    profile.value.instrument.country,
    profile.value.issuerCountry,
  ]),
)
const industries = computed(() => choices([...references.value.industries.map((i) => i.name), profile.value.industry]))
const industrySector = computed(
  () => references.value.industries.find((i) => i.name === profile.value.industry)?.sector,
)
const sectors = computed(() =>
  choices([...references.value.sectors.map((s) => s.name), profile.value.instrument.sector]),
)
async function loadOrganizations() {
  issuerError.value = ''
  try {
    ;[organizations.value, references.value] = await Promise.all([
      api('listOrganizations', {}),
      api('getReferenceData', {}),
    ])
  } catch (e) {
    issuerError.value = apiError(e)
  }
}
async function loadProfile() {
  loading.value = true
  issue.value = ''
  try {
    if (props.id) profile.value = await api('getInstrumentProfile', { path: { id: props.id } })
    savedMapping.value = mappingSnapshot()
    if (props.id) await loadSyncStatus()
    savedCik.value = profile.value.secCik ?? null
    issuerChoice.value = profile.value.issuerId || (profile.value.issuer || profile.value.secCik ? 'new' : 'none')
    issuerBaseline = issuerSnapshot()
    savedIssuer.value = profile.value.issuerId ?? null
    ready.value = true
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    loading.value = false
  }
}
onMounted(() => {
  void loadProfile()
  void loadOrganizations()
})
async function submit() {
  if (syncing.value || busy.value) return
  busy.value = true
  issue.value = saved.value = ''
  try {
    const body = {
      ...profile.value,
      syncFundamentals: profile.value.instrument.kind === 'STOCK' && profile.value.syncFundamentals,
      expenseRatio: String(profile.value.expenseRatio ?? '').trim() || null,
    }
    if (props.id) await api('replaceInstrumentProfile', { path: { id: props.id }, body })
    else await api('createInstrumentProfile', { body })
    if (props.id) await Promise.all([loadProfile(), loadOrganizations(), priceFeeds.value?.refresh()])
    saved.value = 'Gespeichert.'
    if (fromMapping) await navigateTo(pagePaths.instrumentMappings)
    else if (!props.id) await navigateTo(pagePaths.editInstrument(profile.value.instrument.id))
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="catalog-editor">
    <p v-if="loading" role="status">Stammdaten werden geladen …</p>
    <p v-if="issue" role="alert">
      {{ issue }}
      <UButton v-if="!ready" variant="outline" @click="loadProfile">Erneut laden</UButton>
    </p>
    <form v-if="ready" class="surface" @submit.prevent="submit()">
      <h2>{{ id ? profile.instrument.name : 'Stammdaten' }}</h2>
      <p>Felder mit * sind Pflichtfelder.</p>
      <p v-if="fromMapping">Prüfe die Angaben aus dem Import. Nach dem Speichern kannst du das Instrument zuordnen.</p>
      <fieldset :disabled="busy">
        <label
          >Katalog-ID *<input
            v-model.trim="profile.instrument.id"
            required
            pattern="[a-z0-9][a-z0-9._\-]{0,95}"
            :disabled="!!id"
          /><small v-if="!id"
            >1–96 Zeichen. Beginne mit einem Kleinbuchstaben (a–z) oder einer Ziffer. Danach sind auch Punkt,
            Unterstrich und Bindestrich erlaubt.</small
          ></label
        >
        <label>Name *<input v-model.trim="profile.instrument.name" required maxlength="200" /></label>
        <label
          >Instrumententyp<select v-model="profile.instrument.kind">
            <option value="STOCK">Aktie</option>
            <option>ETF</option>
            <option value="BOND_ETF">Anleihen-ETF</option>
            <option value="FUND">Fonds</option>
            <option>ETC</option>
            <option value="CRYPTO">Krypto</option>
          </select></label
        >
        <label>Symbol *<input v-model.trim="profile.instrument.symbol" required /></label>
        <label>ISIN<input v-model.trim="profile.instrument.isin" maxlength="12" /></label>
        <label
          >Instrumentenwährung *<select v-model="profile.instrument.currency" required>
            <option value="">Bitte wählen</option>
            <option v-for="item in currencies" :key="item" :value="item">
              {{ item
              }}{{ currencyNames.get(item) && currencyNames.get(item) !== item ? ' · ' + currencyNames.get(item) : '' }}
            </option>
          </select></label
        >
        <label v-if="industrySector">Sektor der Branche<input :value="industrySector" readonly /></label>
        <label v-else
          >Sektor des Instruments<select v-model="profile.instrument.sector">
            <option value="">Bitte wählen</option>
            <option v-for="item in sectors" :key="item">{{ item }}</option>
          </select></label
        >
        <label
          >Land / Domizil<select v-model="profile.instrument.country">
            <option value="">Bitte wählen</option>
            <option v-for="item in countries" :key="item">{{ item }}</option>
          </select></label
        >
        <label>Produktbeschreibung<textarea v-model="profile.description" rows="3" /></label>
      </fieldset>
      <h3>Unternehmen oder Emittent</h3>
      <p v-if="issuerError" role="alert">
        Katalogoptionen konnten nicht geladen werden. {{ issuerError }}
        <UButton type="button" variant="link" @click="loadOrganizations">Erneut laden</UButton>
      </p>
      <p v-if="issuerChoice === 'none'">Beim Speichern hat dieses Instrument keine zugeordnete Gesellschaft.</p>
      <p v-else-if="profile.issuerId && !linkingIssuer">
        Änderungen an „{{ profile.issuer }}“ gelten für alle Instrumente dieser Gesellschaft.
      </p>
      <p v-else-if="issuerChoice === 'new'">
        Gib den Namen oder bei Aktien die SEC-CIK ein. Bei einem Treffer wird die bestehende Gesellschaft zugeordnet.
      </p>
      <p v-if="profile.instrument.kind === 'STOCK' && profile.secCik && !profile.issuer">
        Ohne eingetragenen Gesellschaftsnamen verwendet Stockify beim Speichern den Namen des Instruments oder die zuvor
        zugeordnete Gesellschaft.
      </p>
      <fieldset :disabled="busy">
        <label
          >Gesellschaft zuordnen
          <select :value="issuerChoice" @change="selectIssuer">
            <option value="none">Keine Zuordnung</option>
            <option value="new">Gesellschaft anlegen</option>
            <option
              v-if="profile.issuerId && !organizations.some((item) => item.id === profile.issuerId)"
              :value="profile.issuerId"
            >
              {{ profile.issuer }}
            </option>
            <option v-for="o in organizations" :key="o.id" :value="o.id">
              {{ o.name }}{{ o.secCik ? ' · ' + o.secCik : '' }}
            </option>
          </select>
        </label>
      </fieldset>
      <p v-if="linkingIssuer">Speichere zuerst die Zuordnung. Anschließend kannst du die gemeinsamen Angaben ändern.</p>
      <fieldset v-if="issuerChoice !== 'none'" :disabled="busy || linkingIssuer">
        <label
          >Name der Gesellschaft<input
            v-model.trim="profile.issuer"
            maxlength="200"
            :required="!!profile.issuerId || !profile.secCik"
        /></label>
        <label
          >Branche<select v-model="profile.industry">
            <option value="">Bitte wählen</option>
            <option v-for="item in industries" :key="item">{{ item }}</option>
          </select></label
        >
        <label v-if="profile.instrument.kind === 'STOCK'"
          >SEC-CIK des Unternehmens (optional)<input
            v-model.trim="profile.secCik"
            inputmode="numeric"
            pattern="[0-9]{1,10}"
            maxlength="10"
            placeholder="z. B. 0001000184"
        /></label>
        <label
          >Sitzland<select v-model="profile.issuerCountry">
            <option value="">Bitte wählen</option>
            <option v-for="item in countries" :key="item">{{ item }}</option>
          </select></label
        >
        <label>Unternehmensbeschreibung<textarea v-model="profile.companyDescription" rows="3" /></label>
      </fieldset>
      <template v-if="fund">
        <h3>Fondsprofil</h3>
        <fieldset :disabled="busy">
          <label
            >Abgebildeter Index (optional)<input
              v-model.trim="profile.benchmark"
              maxlength="200"
              placeholder="z. B. MSCI World"
          /></label>
          <label
            >Laufende Kosten (% p. a.)<input
              v-model="profile.expenseRatio"
              type="number"
              step="0.00001"
              min="0"
              max="100"
          /></label>
          <label
            >Ertragsverwendung<select v-model="profile.distribution">
              <option value="">Unbekannt</option>
              <option value="DISTRIBUTING">Ausschüttend</option>
              <option value="ACCUMULATING">Thesaurierend</option>
            </select></label
          >
          <label>Replikationsmethode<input v-model.trim="profile.replication" /></label>
        </fieldset>
      </template>
      <h3>EODHD-Zuordnung</h3>
      <p v-if="id">
        Für den Direktabruf sind Symbol und Handelswährung erforderlich.
        <template v-if="syncStatus?.marketDataConfigured"
          >Der automatische Abgleich läuft über Market Data. Für dessen Kurse reicht die ISIN oder das
          Kryptokürzel.</template
        >
      </p>
      <fieldset :disabled="busy">
        <label
          >EODHD-Anbietersymbol<input
            v-model.trim="profile.providerSymbol"
            placeholder="AAPL.US"
            :required="profile.syncEnabled || (profile.syncFundamentals && profile.instrument.kind === 'STOCK')"
        /></label>
        <label
          >Kurswährung<select v-model="profile.quoteCurrency" :required="!!profile.providerSymbol">
            <option value="">Bitte wählen</option>
            <option v-for="item in currencies" :key="item" :value="item">
              {{ item
              }}{{ currencyNames.get(item) && currencyNames.get(item) !== item ? ' · ' + currencyNames.get(item) : '' }}
            </option>
          </select></label
        >
        <label
          ><input v-model="profile.syncEnabled" type="checkbox" /> Kurse regelmäßig abrufen (nur im
          Direktbetrieb)</label
        >
        <label v-if="profile.instrument.kind === 'STOCK'"
          ><input v-model="profile.syncFundamentals" type="checkbox" /> Jahresberichte mit abrufen</label
        >
      </fieldset>
      <UButton type="submit" :loading="busy" :disabled="syncing">Stammdaten speichern</UButton>
      <p v-if="saved" role="status" class="mt-2">{{ saved }}</p>
    </form>
    <section v-if="ready && id" class="surface grid gap-3" aria-labelledby="sync-title">
      <h2 id="sync-title">Kurse und Splits abrufen</h2>
      <div v-if="syncStatus" class="flex flex-wrap items-end gap-3">
        <label v-if="syncStatus.marketDataConfigured"
          >Abrufquelle
          <select v-model="syncSource" :disabled="busy || syncing">
            <option value="MARKET_DATA">Market Data (Standard)</option>
            <option value="DIRECT">EODHD direkt</option>
          </select>
        </label>
        <UButton
          type="button"
          icon="i-lucide-download"
          :loading="syncing"
          :disabled="busy || syncing || !!syncHint"
          @click="syncPrices"
        >
          {{ syncSource === 'MARKET_DATA' ? 'Aus Market Data übernehmen' : 'Direkt bei EODHD abrufen' }}
        </UButton>
      </div>
      <p v-if="syncHint && !syncIssue">{{ syncHint }}</p>
      <template v-else-if="syncStatus && !syncHint">
        <p v-if="syncSource === 'MARKET_DATA'">
          Liest die in Market Data gespeicherten Daten. Es wird kein Anbieterabruf gestartet.
        </p>
        <p v-else>
          {{ syncStatus.symbol }} · {{ syncStatus.quoteCurrency }} ·
          {{ (profile.instrument.kind === 'CRYPTO' ? 1 : 2) + (syncStatus.fundamentalsEnabled ? 10 : 0) }}
          {{ profile.instrument.kind === 'CRYPTO' ? 'EODHD-Credit' : 'EODHD-Credits' }} in Core
        </p>
        <p v-if="syncStatus.fundamentalsEnabled">Der Abruf umfasst auch EODHD-Jahresberichte.</p>
      </template>
      <div v-if="syncMessage" role="status" class="text-sm">{{ syncMessage }}</div>
      <div v-if="syncIssue" role="alert" class="text-sm text-error">
        {{ syncIssue }}
        <UButton v-if="!syncStatus" variant="link" @click="loadSyncStatus">Erneut laden</UButton>
      </div>
    </section>
    <CatalogPriceFeeds v-if="ready && id" :key="id" ref="priceFeeds" :id="id" />
    <section v-if="ready && id" class="surface">
      <h2>Manueller Kurs</h2>
      <UButton class="mt-2" variant="outline" @click="manualPriceOpen = true">Kurs eintragen</UButton>
      <ResearchManualPrice
        v-model:open="manualPriceOpen"
        :asset="profile.instrument"
        :api-base="apiBase"
        @saved="priceFeeds?.refresh()"
      />
    </section>
    <CatalogReports
      ref="reports"
      :sync-status="syncStatus"
      v-if="ready && id && profile.instrument.kind === 'STOCK'"
      :key="id"
      :id="id"
      :instrument-currency="profile.instrument.currency"
      :currencies="currencies"
      :issuer-cik="savedCik"
    />
  </div>
</template>
<style scoped>
.catalog-editor {
  display: grid;
  gap: 1rem;
}
.surface {
  padding: 1.25rem;
}
.surface h2 {
  font-size: 1.2rem;
  font-weight: 650;
}
.surface h3 {
  margin-top: 1rem;
  font-weight: 650;
}
.surface p {
  color: var(--muted);
  font-size: 0.875rem;
}
fieldset {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  gap: 0.8rem;
  margin: 1rem 0;
}
label {
  display: block;
  font-size: 0.85rem;
}
input:not([type='checkbox']),
textarea,
select {
  display: block;
  width: 100%;
  margin-top: 0.25rem;
  padding: 0.45rem 0.6rem;
  border: 1px solid var(--line);
  border-radius: 0.5rem;
}
input[type='checkbox'] {
  vertical-align: middle;
}
</style>
