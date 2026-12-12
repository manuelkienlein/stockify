<script setup lang="ts">
import { blankProfile, catalogClient, type CatalogProfile } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { choices } from '~/features/catalog/utils/catalog-options'
import type { Organization, References, Run } from '~/shared/api/generated/stockify'

const props = defineProps<{ id?: string }>()
const apiBase = useApiBase()
const api = catalogClient(apiBase)
const profile = ref(blankProfile())
const savedCik = ref<string | null>(null)
const savedIssuer = ref<string | null>(null)
const linkingIssuer = computed(() => !!profile.value.issuerId && savedIssuer.value !== profile.value.issuerId)

const organizations = ref<Organization[]>([])
function selectIssuer() {
  const match = organizations.value.find((item) => item.id === profile.value.issuerId)
  profile.value.secCik = match?.secCik ?? ''
  Object.assign(profile.value, {
    issuer: match?.name ?? '',
    industry: match?.industry ?? '',
    issuerCountry: match?.country ?? '',
    companyDescription: match?.description ?? '',
  })
}
const manualPriceOpen = ref(false)
const loading = ref(false)
const issuerError = ref('')
const ready = ref(false)
const busy = ref(false)
const issue = ref('')
const saved = ref('')
const fund = computed(() => ['FUND', 'ETF', 'BOND_ETF'].includes(profile.value.instrument.kind))
const path = computed(() => '/api/v1/catalog/instruments/' + encodeURIComponent(profile.value.instrument.id))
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
      api<Organization[]>('/api/v1/catalog/organizations'),
      api<References>('/api/v1/catalog/references'),
    ])
  } catch (e) {
    issuerError.value = apiError(e)
  }
}
async function loadProfile() {
  loading.value = true
  issue.value = ''
  try {
    if (props.id)
      profile.value = await api<CatalogProfile>('/api/v1/catalog/instruments/' + encodeURIComponent(props.id))
    savedCik.value = profile.value.secCik
    savedIssuer.value = profile.value.issuerId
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
async function submit(kind: 'profile' | 'sync') {
  busy.value = true
  issue.value = saved.value = ''
  try {
    if (kind === 'sync') {
      const result = await api<Run>(path.value + '/sync', { method: 'POST' })
      saved.value = result.pricesUpserted + ' Kursbeobachtungen übernommen.'
      issue.value = result.failure?.message || ''
      return
    }
    if (kind === 'profile') {
      await api(path.value, {
        method: props.id ? 'PUT' : 'POST',
        body: {
          ...profile.value,
          syncFundamentals: profile.value.instrument.kind === 'STOCK' && profile.value.syncFundamentals,
          expenseRatio: String(profile.value.expenseRatio ?? '').trim() || null,
        },
      })
    }
    if (props.id) await Promise.all([loadProfile(), loadOrganizations()])
    saved.value = 'Gespeichert.'
    if (!props.id) await navigateTo('/admin/katalog/' + encodeURIComponent(profile.value.instrument.id) + '/bearbeiten')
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
    <p v-if="saved" role="status">{{ saved }}</p>
    <form v-if="ready" class="surface" @submit.prevent="submit('profile')">
      <h2>{{ id ? profile.instrument.name : 'Stammdaten' }}</h2>
      <fieldset :disabled="busy">
        <label
          >Katalog-ID<input
            v-model.trim="profile.instrument.id"
            required
            pattern="[a-z0-9][a-z0-9._\-]{0,95}"
            :disabled="!!id"
        /></label>
        <label>Name<input v-model.trim="profile.instrument.name" required maxlength="200" /></label>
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
        <label>Symbol<input v-model.trim="profile.instrument.symbol" required /></label>
        <label>ISIN<input v-model.trim="profile.instrument.isin" maxlength="12" /></label>
        <label
          >Instrumentenwährung<select v-model="profile.instrument.currency" required>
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
      <p>Die Angaben gelten für alle Instrumente derselben Gesellschaft.</p>
      <p v-if="profile.instrument.kind === 'STOCK' && profile.secCik && !profile.issuer">
        Ohne eingetragenen Gesellschaftsnamen verwendet Stockify beim Speichern den Namen des Instruments oder die zuvor
        zugeordnete Gesellschaft.
      </p>
      <fieldset :disabled="busy">
        <label
          >Gesellschaft zuordnen
          <select v-model="profile.issuerId" @change="selectIssuer">
            <option :value="null">Neue oder keine Gesellschaft</option>
            <option v-for="o in organizations" :key="o.id" :value="o.id">
              {{ o.name }}{{ o.secCik ? ' · ' + o.secCik : '' }}
            </option>
          </select>
        </label>
      </fieldset>
      <p v-if="linkingIssuer">Speichere zuerst die Zuordnung. Anschließend kannst du die gemeinsamen Angaben ändern.</p>
      <p v-if="profile.pendingSecCik && profile.issuerId === savedIssuer" role="status">
        Die SEC-CIK <strong>{{ profile.pendingSecCik }}</strong> war mehreren Gesellschaften zugeordnet. Der SEC-Abruf
        ist pausiert. Prüfe die Kennung und trage die richtige CIK unten ein. Wenn du das Feld leer lässt, bleibt die
        Zuordnung offen.
      </p>
      <fieldset :disabled="busy || linkingIssuer">
        <label
          >Name der Gesellschaft<input v-model.trim="profile.issuer" maxlength="200" :required="!!profile.issuerId"
        /></label>
        <label
          >Branche<select v-model="profile.industry">
            <option value="">Bitte wählen</option>
            <option v-for="item in industries" :key="item">{{ item }}</option>
          </select></label
        >
        <label v-if="profile.instrument.kind === 'STOCK' || (profile.pendingSecCik && profile.issuerId === savedIssuer)"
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
      <h3>Kursversorgung</h3>
      <fieldset :disabled="busy">
        <label
          >EODHD-Symbol mit Handelsplatz<input
            v-model.trim="profile.providerSymbol"
            placeholder="AAPL.US"
            :required="profile.syncEnabled"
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
        <label><input v-model="profile.syncEnabled" type="checkbox" /> Kurse regelmäßig abrufen</label>
        <label v-if="profile.instrument.kind === 'STOCK'"
          ><input v-model="profile.syncFundamentals" type="checkbox" /> Jahresberichte mit abrufen</label
        >
      </fieldset>
      <UButton type="submit" :loading="busy">Stammdaten speichern</UButton>
      <UButton
        v-if="id && profile.syncEnabled"
        class="ml-2"
        variant="outline"
        type="button"
        :disabled="busy"
        @click="submit('sync')"
        >Gespeicherten Feed jetzt abrufen</UButton
      >
    </form>
    <section v-if="ready && id" class="surface">
      <h2>Manueller Kurs</h2>
      <UButton class="mt-2" variant="outline" @click="manualPriceOpen = true">Kurs eintragen</UButton>
      <ResearchManualPrice v-model:open="manualPriceOpen" :asset="profile.instrument" :api-base="apiBase" />
    </section>
    <CatalogReports
      v-if="ready && id && profile.instrument.kind === 'STOCK'"
      :key="id"
      :id="id"
      :instrument-currency="profile.instrument.currency"
      :currencies="currencies"
      :issuer-cik="savedCik"
      :sec-pending="!!profile.pendingSecCik"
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
