<script setup lang="ts">
import { apiError, createApiClient } from '~/shared/api/http'
import type { Portfolio } from '~/shared/api/generated/stockify'
import { pagePaths } from '~/shared/utils/page-paths'

const open = defineModel<boolean>('open', { required: true })
const api = createApiClient(useApiBase())
const auth = useAuth()
const toast = useToast()
const portfolios = shallowRef<Portfolio[]>([])
const loading = ref(false)
const failed = ref(false)
const switching = ref(false)
const activeId = computed(() => auth.user.value?.portfolioId)
const active = computed(() => portfolios.value.find((item) => item.id === activeId.value))

async function load() {
  if (loading.value) return
  loading.value = true
  failed.value = false
  try {
    portfolios.value = await api('listPortfolios', {})
  } catch {
    failed.value = true
  } finally {
    loading.value = false
  }
}
onMounted(load)
watch(activeId, (id) => {
  if (id && !active.value) void load()
})

async function activate(id: string) {
  if (switching.value || id === activeId.value) return
  const owner = auth.user.value?.id
  switching.value = true
  try {
    const prefs = await api('getPortfolioPreferences', {})
    if (!owner || owner !== auth.user.value?.id) return
    await auth.selectPortfolio(id, prefs.displayCurrency)
  } catch (error) {
    toast.add({ title: 'Depotwechsel fehlgeschlagen', description: apiError(error), color: 'error' })
    await load()
  } finally {
    switching.value = false
  }
}
</script>

<template>
  <div class="w-56 min-w-0 shrink">
    <UButton v-if="failed" color="neutral" variant="outline" icon="i-lucide-refresh-cw" @click="load">
      Depots erneut laden
    </UButton>
    <USelectMenu
      v-else
      id="active-portfolio"
      v-model:open="open"
      variant="ghost"
      :model-value="activeId"
      :items="portfolios"
      value-key="id"
      label-key="name"
      :aria-label="active ? 'Depot wechseln, aktuell ' + active.name : 'Depot auswählen'"
      :title="active?.name"
      icon="i-lucide-wallet"
      :content="{ align: 'start' }"
      :search-input="portfolios.length > 5 ? { placeholder: 'Depot suchen …' } : false"
      :filter-fields="['name', 'baseCurrency']"
      :loading="loading || switching"
      :disabled="loading || switching"
      :ui="{ leadingIcon: 'text-primary', content: 'w-64 max-w-[90vw]', itemLabel: 'whitespace-normal wrap-anywhere' }"
      class="w-full min-w-0 rounded-lg py-2"
      @update:model-value="activate"
    >
      <span class="truncate font-semibold">{{ active?.name ?? (loading ? 'Laden …' : 'Depot wählen') }}</span>
      <template #empty>Kein Depot gefunden</template>
      <template #content-bottom>
        <div class="border-t border-default p-1">
          <UButton
            :to="pagePaths.portfolios"
            class="w-full"
            icon="i-lucide-settings-2"
            color="neutral"
            variant="ghost"
            @click="open = false"
          >
            Depots verwalten
          </UButton>
        </div>
      </template>
    </USelectMenu>
  </div>
</template>
