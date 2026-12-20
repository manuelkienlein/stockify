<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { blankProfile, catalogClient } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { choices } from '~/features/catalog/utils/catalog-options'
import type { InstrumentInput, Organization, References, Status } from '~/shared/api/generated/stockify'

const props = defineProps<{ id?: string }>()
const apiBase = useApiBase()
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
const prices = useTemplateRef('prices')
const mapping = useTemplateRef('mapping')
const instrument = shallowRef<InstrumentInput>()
const tab = ref('profile')
const visited = reactive(new Set<string>())
watch(tab, (value) => visited.add(value))
const tabs = computed(() => [
  { label: 'Stammdaten', value: 'profile', slot: 'profile', icon: 'i-lucide-file-text' },
  ...(instrument.value
    ? [
        {
          label: instrument.value.kind === 'CRYPTO' ? 'Kurse' : 'Kurse & Splits',
          value: 'prices',
          slot: 'prices',
          icon: 'i-lucide-chart-line',
        },
      ]
    : []),
  ...(instrument.value?.kind === 'STOCK'
    ? [{ label: 'Berichte', value: 'reports', slot: 'reports', icon: 'i-lucide-chart-column' }]
    : []),
])
async function configure(direct: boolean) {
  tab.value = 'profile'
  await nextTick()
  if (direct && mapping.value) {
    mapping.value.open = true
    mapping.value.querySelector('input')?.focus()
  }
}
const reports = useTemplateRef('reports')
const syncStatus = shallowRef<Status>()
const syncing = ref(false)
const syncIssue = ref('')
let statusRequest = 0
const savedMapping = ref('')
const mappingChanged = computed(() => savedMapping.value !== mappingSnapshot())
const reportMappingChanged = computed(
  () =>
    mappingChanged.value ||
    savedCik.value !== (profile.value.secCik || null) ||
    savedIssuer.value !== (profile.value.issuerId || null),
)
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
async function loadSyncStatus() {
  if (!props.id) return
  const current = ++statusRequest
  syncIssue.value = ''
  syncStatus.value = undefined
  try {
    const status = await api('getInstrumentSyncStatus', { path: { id: props.id } })
    if (current === statusRequest) syncStatus.value = status
  } catch (e) {
    if (current === statusRequest) syncIssue.value = apiError(e)
  }
}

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
    if (props.id) {
      instrument.value = { ...profile.value.instrument }
      void loadSyncStatus()
    }
    savedCik.value = profile.value.secCik || null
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
    if (props.id) await Promise.all([loadProfile(), loadOrganizations(), prices.value?.refresh()])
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
    <header v-if="instrument" class="view-heading flex-wrap">
      <div>
        <h1>{{ instrument.name }}</h1>
        <p class="view-subtitle">
          {{ [instrument.symbol, instrument.isin, instrument.currency].filter(Boolean).join(' · ') }}
        </p>
      </div>
      <UButton
        color="neutral"
        variant="outline"
        trailing-icon="i-lucide-arrow-up-right"
        :to="pagePaths.researchInstrument(instrument.id)"
        >Research</UButton
      >
    </header>
    <UTabs
      v-if="ready"
      v-model="tab"
      :items="tabs"
      :unmount-on-hide="false"
      variant="link"
      :ui="{
        list: id ? 'w-full overflow-x-auto' : 'hidden',
        trigger: 'shrink-0 flex-none whitespace-nowrap',
        content: 'min-w-0 pt-2',
      }"
    >
      <template #profile>
        <form class="surface" @submit.prevent="submit()" @input="saved = ''">
          <div class="surface-heading">
            <h2>Instrument</h2>
            <span v-if="id" class="text-sm text-muted break-all">Katalog-ID · {{ id }}</span>
          </div>
          <p v-if="fromMapping">
            Prüfe die Angaben aus dem Import. Nach dem Speichern kannst du das Instrument zuordnen.
          </p>
          <fieldset :disabled="busy">
            <label v-if="!id" class="wide"
              >Katalog-ID *<input
                v-model.trim="profile.instrument.id"
                required
                pattern="[a-z0-9][a-z0-9._\-]{0,95}"
              /><small
                >1–96 Zeichen. Beginne mit einem Kleinbuchstaben (a–z) oder einer Ziffer. Danach sind auch Punkt,
                Unterstrich und Bindestrich erlaubt.</small
              ></label
            >
            <label class="half">Name *<input v-model.trim="profile.instrument.name" required maxlength="200" /></label>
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
                  }}{{
                    currencyNames.get(item) && currencyNames.get(item) !== item ? ' · ' + currencyNames.get(item) : ''
                  }}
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
            <label class="wide">Produktbeschreibung<textarea v-model="profile.description" rows="2" /></label>
          </fieldset>
          <h3>Gesellschaft</h3>
          <p v-if="issuerError" role="alert">
            Katalogoptionen konnten nicht geladen werden. {{ issuerError }}
            <UButton type="button" variant="link" @click="loadOrganizations">Erneut laden</UButton>
          </p>
          <p v-if="profile.issuerId && !linkingIssuer">
            Änderungen an „{{ profile.issuer }}“ gelten für alle Instrumente dieser Gesellschaft.
          </p>
          <p v-else-if="issuerChoice === 'new'">
            Gib den Namen oder bei Aktien die SEC-CIK ein. Bei einem Treffer wird die bestehende Gesellschaft
            zugeordnet.
          </p>
          <p v-if="profile.instrument.kind === 'STOCK' && profile.secCik && !profile.issuer">
            Ohne eingetragenen Gesellschaftsnamen verwendet Stockify beim Speichern den Namen des Instruments oder die
            zuvor zugeordnete Gesellschaft.
          </p>
          <fieldset class="issuer-fields" :disabled="busy">
            <label class="half"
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
            <template v-if="issuerChoice !== 'none'">
              <p v-if="linkingIssuer" class="wide">
                Speichere zuerst die Zuordnung. Anschließend kannst du die gemeinsamen Angaben ändern.
              </p>
              <label class="half"
                >Name der Gesellschaft<input
                  v-model.trim="profile.issuer"
                  :disabled="linkingIssuer"
                  maxlength="200"
                  :required="!!profile.issuerId || !profile.secCik"
              /></label>
              <label
                >Branche<select v-model="profile.industry" :disabled="linkingIssuer">
                  <option value="">Bitte wählen</option>
                  <option v-for="item in industries" :key="item">{{ item }}</option>
                </select></label
              >
              <label v-if="profile.instrument.kind === 'STOCK'"
                >SEC-CIK<input
                  v-model.trim="profile.secCik"
                  :disabled="linkingIssuer"
                  inputmode="numeric"
                  pattern="[0-9]{1,10}"
                  maxlength="10"
                  placeholder="z. B. 0001000184"
              /></label>
              <label
                >Sitzland<select v-model="profile.issuerCountry" :disabled="linkingIssuer">
                  <option value="">Bitte wählen</option>
                  <option v-for="item in countries" :key="item">{{ item }}</option>
                </select></label
              >
              <label class="wide"
                >Unternehmensbeschreibung<textarea
                  v-model="profile.companyDescription"
                  :disabled="linkingIssuer"
                  rows="2"
                />
              </label>
            </template>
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
          <details ref="mapping" @invalid.capture="mapping && (mapping.open = true)">
            <summary>
              EODHD-Zuordnung
              <span class="text-sm text-muted font-normal">{{
                profile.providerSymbol
                  ? [profile.providerSymbol, profile.quoteCurrency].filter(Boolean).join(' · ')
                  : 'Optional'
              }}</span>
            </summary>
            <p v-if="syncStatus?.marketDataConfigured">
              Automatische Abrufe laufen über Market Data. Ein EODHD-Symbol grenzt die Auswahl der Notierung ein.
            </p>
            <p v-else>Für den Direktabruf sind Symbol und Handelswährung erforderlich.</p>
            <fieldset :disabled="busy">
              <label class="half"
                >EODHD-Anbietersymbol<input
                  v-model.trim="profile.providerSymbol"
                  placeholder="AAPL.US"
                  :required="profile.syncEnabled || (profile.syncFundamentals && profile.instrument.kind === 'STOCK')"
              /></label>
              <label class="half"
                >Kurswährung<select v-model="profile.quoteCurrency" :required="!!profile.providerSymbol">
                  <option value="">Bitte wählen</option>
                  <option v-for="item in currencies" :key="item" :value="item">
                    {{ item
                    }}{{
                      currencyNames.get(item) && currencyNames.get(item) !== item ? ' · ' + currencyNames.get(item) : ''
                    }}
                  </option>
                </select></label
              >
              <label class="check"
                ><input v-model="profile.syncEnabled" type="checkbox" /> Kurse regelmäßig abrufen (nur im
                Direktbetrieb)</label
              >
              <label v-if="profile.instrument.kind === 'STOCK'" class="check"
                ><input v-model="profile.syncFundamentals" type="checkbox" /> Jahresberichte mit abrufen</label
              >
            </fieldset>
          </details>
          <div class="flex flex-wrap items-center gap-3">
            <UButton type="submit" :loading="busy" :disabled="syncing">Stammdaten speichern</UButton>
            <span v-if="saved" role="status" class="text-sm">{{ saved }}</span>
            <span class="text-sm text-muted">* Pflichtfeld</span>
          </div>
        </form>
      </template>
      <template #prices>
        <CatalogPriceSync
          v-if="instrument && visited.has('prices')"
          ref="prices"
          :instrument="instrument"
          :status="syncStatus"
          :busy="busy"
          :mapping-changed="mappingChanged"
          v-model:syncing="syncing"
          @configure="configure"
          @reports-updated="reports?.refresh()"
        />
      </template>
      <template #reports>
        <CatalogReports
          v-if="instrument && visited.has('reports')"
          ref="reports"
          :sync-status="syncStatus"
          :id="instrument.id"
          :instrument-currency="instrument.currency"
          :currencies="currencies"
          :issuer-cik="savedCik"
          :mapping-changed="busy || reportMappingChanged"
        />
      </template>
    </UTabs>
    <template v-if="tab !== 'profile' && !syncStatus">
      <p v-if="syncIssue" role="alert" class="text-error text-sm">
        {{ syncIssue }} <UButton variant="link" @click="loadSyncStatus">Abrufquellen erneut laden</UButton>
      </p>
      <p v-else role="status">Abrufquellen werden geladen …</p>
    </template>
  </div>
</template>

<style scoped>
.catalog-editor {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 1rem;
}
.view-heading {
  margin-bottom: 0;
  overflow-wrap: anywhere;
}
.surface {
  padding: clamp(1rem, 3vw, 1.5rem);
  container-type: inline-size;
}
.surface h3,
details {
  padding-top: 1rem;
  border-top: 1px solid var(--line);
}
.surface h3,
summary {
  font-weight: 650;
}
details {
  margin-bottom: 1rem;
}
summary {
  cursor: pointer;
}
summary span {
  margin-left: 0.5rem;
}
.surface p {
  color: var(--muted);
  font-size: 0.875rem;
  margin-top: 0.35rem;
}
fieldset {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 0.9rem;
  margin: 1rem 0 1.25rem;
  min-width: 0;
}
.wide {
  grid-column: 1 / -1;
}
.half,
.check {
  grid-column: span 2;
}
label {
  min-width: 0;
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
.check {
  display: flex;
  align-items: center;
  gap: 0.5rem;
}
@container (min-width: 50.01rem) {
  .issuer-fields {
    grid-template-columns: repeat(6, minmax(0, 1fr));
  }
  .issuer-fields > label:not(.wide, .half) {
    grid-column: span 2;
  }
  .issuer-fields > .half {
    grid-column: span 3;
  }
}
@container (max-width: 50rem) {
  fieldset {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@container (max-width: 30rem) {
  fieldset {
    grid-template-columns: minmax(0, 1fr);
  }
  .half,
  .check {
    grid-column: auto;
  }
}
</style>
