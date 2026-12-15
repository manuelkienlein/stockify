<script setup lang="ts">
import { apiError, createApiClient } from '~/shared/api/http'
import type { Portfolio } from '~/shared/api/generated/stockify'

const api = createApiClient(useApiBase())
const auth = useAuth()
const toast = useToast()
const { currencies, loadCurrencies } = useCurrencyCodes()
const portfolios = ref<Portfolio[]>([])
const selected = ref('')
const display = ref('')
const name = ref('')
const currency = ref('EUR')
const creating = ref(false)
const busy = ref(false)
const issue = ref('')
const allowed = computed(() => currencies.value.filter((code) => /^[A-Z]{3}$/.test(code) && code !== 'GBX'))
const base = computed(() =>
  creating.value ? currency.value : portfolios.value.find((p) => p.id === selected.value)?.baseCurrency,
)
const options = computed(() => portfolios.value.map((p) => ({ label: p.name + ' · ' + p.baseCurrency, value: p.id })))
const displayOptions = computed(() => [
  { label: 'Nur Depotwährung', value: 'none' },
  ...allowed.value.filter((c) => c !== base.value).map((c) => ({ label: c, value: c })),
])
watch(base, (value) => {
  if (value === display.value) display.value = 'none'
})

async function load() {
  busy.value = true
  issue.value = ''
  try {
    const [list, prefs] = await Promise.all([
      api('listPortfolios', {}),
      api('getPortfolioPreferences', {}),
      loadCurrencies(),
    ])
    portfolios.value = list
    selected.value = prefs.portfolioId
    display.value = prefs.displayCurrency ?? 'none'
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    busy.value = false
  }
}
onMounted(load)

async function save() {
  if (busy.value || !selected.value || (creating.value && !name.value.trim())) return
  issue.value = ''
  busy.value = true
  try {
    if (creating.value) {
      const created = await api('createPortfolio', {
        body: {
          id: 'depot-' + crypto.getRandomValues(new Uint32Array(4)).join('-'),
          name: name.value.trim(),
          baseCurrency: currency.value,
        },
      })
      portfolios.value.push(created)
      selected.value = created.id
      creating.value = false
      name.value = ''
    }
    await api('selectPortfolio', {
      body: { portfolioId: selected.value, displayCurrency: display.value === 'none' ? null : display.value },
    })
    await auth.checkSession(true)
    if (auth.user.value?.portfolioId !== selected.value) throw new Error('Session refresh failed')
    toast.add({ title: 'Depoteinstellungen gespeichert', color: 'success' })
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="surface mb-5 grid items-start gap-6 p-5 sm:p-6 lg:grid-cols-[2fr_3fr] lg:gap-12">
    <div>
      <h2 class="mb-2 flex items-center gap-2">
        <UIcon name="i-lucide-wallet" class="text-primary" />Depot &amp; Währung
      </h2>
      <p class="text-sm text-muted">
        Die Depotwährung gilt für Buchungen, Bewertungen und Berichte. Sie wird beim Anlegen festgelegt.
      </p>
    </div>
    <form class="grid gap-4" @submit.prevent="save">
      <UAlert v-if="issue" :description="issue" color="error" role="alert" />
      <UButton v-if="issue && !selected" label="Erneut laden" :loading="busy" @click="load" />
      <template v-if="selected">
        <UFormField v-if="!creating" label="Aktives Depot">
          <USelect v-model="selected" :items="options" class="w-full" :disabled="busy" />
        </UFormField>
        <template v-else>
          <UFormField label="Depotname" required>
            <UInput
              v-model="name"
              class="w-full"
              required
              maxlength="160"
              placeholder="z. B. US-Aktien"
              :disabled="busy"
            />
          </UFormField>
          <UFormField label="Depotwährung" required>
            <USelectMenu v-model="currency" class="w-full" :items="allowed" :disabled="busy" />
          </UFormField>
        </template>
        <UFormField
          label="Zusätzliche Anzeigewährung"
          description="Zeigt den Depotwert in der Übersicht zusätzlich zum letzten verfügbaren Wechselkurs an."
        >
          <USelect v-model="display" :items="displayOptions" class="w-full" :disabled="busy" />
        </UFormField>
        <div class="flex flex-wrap justify-between gap-2">
          <UButton type="button" color="neutral" variant="outline" :disabled="busy" @click="creating = !creating">{{
            creating ? 'Abbrechen' : 'Neues Depot'
          }}</UButton>
          <UButton type="submit" :loading="busy" :disabled="creating && !name.trim()">{{
            creating ? 'Anlegen und auswählen' : 'Speichern'
          }}</UButton>
        </div>
      </template>
    </form>
  </section>
</template>
