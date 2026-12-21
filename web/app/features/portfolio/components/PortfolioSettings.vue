<script setup lang="ts">
import { apiError, createApiClient } from '~/shared/api/http'
import type { Portfolio } from '~/shared/api/generated/stockify'
import { longDate } from '~/shared/utils/format'

type Dialog = { mode: 'create' } | { mode: 'rename' | 'delete'; portfolio: Portfolio }

const api = createApiClient(useApiBase())
const auth = useAuth()
const toast = useToast()
const { currencies, loadCurrencies } = useCurrencyCodes()
const portfolios = ref<Portfolio[]>([])
const activeId = computed(() => auth.user.value?.portfolioId)
const display = ref('none')
const savedDisplay = ref('none')
const name = ref('')
const currency = ref('EUR')
const dialog = ref<Dialog>()
const loading = ref(true)
const busy = ref(false)
const issue = ref('')
const allowed = computed(() => currencies.value.filter((code) => /^[A-Z]{3}$/.test(code) && code !== 'GBX'))
const displayOptions = computed(() => [
  { label: 'Nur Depotwährung', value: 'none' },
  ...allowed.value.map((code) => ({ label: code, value: code })),
])

async function load() {
  loading.value = true
  issue.value = ''
  try {
    const [list, prefs] = await Promise.all([
      api('listPortfolios', {}),
      api('getPortfolioPreferences', {}),
      loadCurrencies(),
    ])
    portfolios.value = list
    display.value = savedDisplay.value = prefs.displayCurrency ?? 'none'
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    loading.value = false
  }
}
onMounted(load)

function open(action: Dialog) {
  issue.value = ''
  name.value = action.mode === 'create' ? '' : action.portfolio.name
  currency.value = 'EUR'
  dialog.value = action
}

function close() {
  if (busy.value) return
  dialog.value = undefined
  issue.value = ''
}

async function run(work: () => Promise<void>) {
  if (busy.value) return
  issue.value = ''
  busy.value = true
  try {
    await work()
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    busy.value = false
  }
}

async function activate(portfolio: Portfolio) {
  await auth.selectPortfolio(portfolio.id, savedDisplay.value === 'none' ? null : savedDisplay.value)
  toast.add({ title: 'Depot ausgewählt', description: portfolio.name, color: 'success' })
}

async function saveDisplay() {
  if (!activeId.value) return
  await auth.selectPortfolio(activeId.value, display.value === 'none' ? null : display.value)
  savedDisplay.value = display.value
  toast.add({ title: 'Anzeigewährung gespeichert', color: 'success' })
}

async function save() {
  const action = dialog.value
  if (!action || (action.mode !== 'delete' && !name.value.trim())) return
  if (action.mode === 'create') {
    const created = await api('createPortfolio', {
      body: {
        id: 'depot-' + crypto.getRandomValues(new Uint32Array(4)).join('-'),
        name: name.value.trim(),
        baseCurrency: currency.value,
      },
    })
    // Creation is already committed even if the subsequent selection fails.
    portfolios.value.push(created)
    dialog.value = undefined
    try {
      await activate(created)
    } catch (e) {
      issue.value = 'Depot angelegt. Der Wechsel ist fehlgeschlagen. ' + apiError(e)
    }
    return
  }

  const path = { portfolioId: action.portfolio.id }
  if (action.mode === 'rename') {
    const updated = await api('renamePortfolio', { path, body: { name: name.value.trim() } })
    portfolios.value = portfolios.value.map((p) => (p.id === updated.id ? updated : p))
    toast.add({ title: 'Depot umbenannt', color: 'success' })
  } else {
    await api('deletePortfolio', { path })
    portfolios.value = portfolios.value.filter((p) => p.id !== path.portfolioId)
    toast.add({ title: 'Leeres Depot gelöscht', color: 'success' })
  }
  dialog.value = undefined
}
</script>

<template>
  <section class="surface mb-5 p-5 sm:p-6" aria-labelledby="portfolio-list">
    <div class="surface-heading flex-wrap">
      <h2 id="portfolio-list">
        Meine Depots <span v-if="portfolios.length" class="tag">{{ portfolios.length }}</span>
      </h2>
      <UButton icon="i-lucide-plus" :disabled="busy || loading || !portfolios.length" @click="open({ mode: 'create' })"
        >Neues Depot</UButton
      >
    </div>
    <p v-if="loading" class="mt-4 text-sm text-muted" role="status">Depots werden geladen …</p>
    <div v-if="issue && !dialog" class="mt-4">
      <UAlert :description="issue" color="error" variant="subtle" role="alert" />
      <UButton variant="link" :disabled="busy" @click="load">Erneut laden</UButton>
    </div>
    <ul class="mt-4 divide-y divide-default">
      <li v-for="p in portfolios" :key="p.id" class="flex flex-wrap items-center justify-between gap-3 py-4 last:pb-0">
        <div class="flex min-w-0 items-center gap-3">
          <span
            class="grid size-10 shrink-0 place-items-center rounded-lg"
            :class="p.id === activeId ? 'bg-violet-50 text-primary' : 'bg-muted text-muted'"
          >
            <UIcon name="i-lucide-wallet" class="size-5" />
          </span>
          <div class="min-w-0">
            <div class="flex flex-wrap items-center gap-2">
              <strong class="wrap-anywhere">{{ p.name }}</strong>
              <span v-if="p.id === activeId" class="tag">Aktiv</span>
            </div>
            <p class="text-sm text-muted">{{ p.baseCurrency }} · Angelegt am {{ longDate(p.createdAt) }}</p>
          </div>
        </div>
        <div class="flex flex-wrap items-center gap-1">
          <UButton v-if="p.id !== activeId" size="sm" variant="outline" :disabled="busy" @click="run(() => activate(p))"
            >Auswählen</UButton
          >
          <UButton
            size="sm"
            variant="ghost"
            color="neutral"
            icon="i-lucide-pencil"
            :aria-label="p.name + ' umbenennen'"
            title="Umbenennen"
            :disabled="busy"
            @click="open({ mode: 'rename', portfolio: p })"
          />
          <UButton
            v-if="p.id !== activeId"
            size="sm"
            variant="ghost"
            color="error"
            icon="i-lucide-trash-2"
            :aria-label="p.name + ' löschen'"
            title="Leeres Depot löschen"
            :disabled="busy"
            @click="open({ mode: 'delete', portfolio: p })"
          />
        </div>
      </li>
    </ul>
  </section>
  <section v-if="portfolios.length" class="surface p-5 sm:p-6">
    <div class="surface-heading">
      <div>
        <h2>Zusätzliche Anzeigewährung</h2>
        <p>
          Die Übersicht zeigt den Depotwert zusätzlich in dieser Währung, wenn sie von der Depotwährung abweicht. Die
          Auswahl gilt für alle deine Depots.
        </p>
      </div>
    </div>
    <form class="mt-4 flex flex-wrap gap-3" @submit.prevent="run(saveDisplay)">
      <USelect
        v-model="display"
        :items="displayOptions"
        class="w-60 max-w-full"
        aria-label="Zusätzliche Anzeigewährung"
        :disabled="busy"
      />
      <UButton type="submit" :disabled="busy || display === savedDisplay">Speichern</UButton>
    </form>
  </section>

  <UModal
    v-if="dialog"
    open
    :title="
      dialog.mode === 'create' ? 'Neues Depot' : dialog.mode === 'rename' ? 'Depot umbenennen' : 'Leeres Depot löschen?'
    "
    :close="!busy"
    :dismissible="!busy"
    @update:open="!$event && close()"
  >
    <template #body>
      <form class="grid gap-4" @submit.prevent="run(save)">
        <template v-if="dialog.mode === 'delete'">
          <p class="wrap-anywhere">„{{ dialog.portfolio.name }}“ wird dauerhaft gelöscht.</p>
          <p class="text-sm text-muted">
            Das ist nur möglich, wenn es keine Buchungen, Importe oder Watchlist-Einträge gibt. Auch stornierte
            Buchungen bleiben geschützt.
          </p>
        </template>
        <template v-else>
          <UFormField label="Depotname" required>
            <UInput
              v-model="name"
              class="w-full"
              autofocus
              required
              maxlength="160"
              placeholder="z. B. Sparpläne"
              :disabled="busy"
            />
          </UFormField>
          <UFormField
            v-if="dialog.mode === 'create'"
            label="Depotwährung"
            required
            description="Die Währung für Buchungen und Bewertungen lässt sich später nicht ändern."
          >
            <USelectMenu v-model="currency" class="w-full" :items="allowed" :disabled="busy" />
          </UFormField>
        </template>
        <UAlert v-if="issue" :description="issue" color="error" variant="subtle" role="alert" />
        <div class="flex flex-wrap justify-end gap-2">
          <UButton type="button" color="neutral" variant="outline" :disabled="busy" @click="close">Abbrechen</UButton>
          <UButton
            type="submit"
            :color="dialog.mode === 'delete' ? 'error' : 'primary'"
            :loading="busy"
            :disabled="dialog.mode !== 'delete' && !name.trim()"
          >
            {{
              dialog.mode === 'create' ? 'Anlegen und auswählen' : dialog.mode === 'rename' ? 'Speichern' : 'Löschen'
            }}
          </UButton>
        </div>
      </form>
    </template>
  </UModal>
</template>
