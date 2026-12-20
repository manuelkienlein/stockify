<script setup lang="ts">
import PriceAlertDialog from '~/features/price-alerts/components/PriceAlertDialog.vue'
import { alertRules, priceText, alertPreview } from '~/features/price-alerts/utils/rules'
import type { PriceAlert } from '~/shared/api/generated/stockify'
import { createApiClient } from '~/shared/api/http'
import { authErrorStatus } from '~/features/auth/composables/useAuth'
import { pagePaths } from '~/shared/utils/page-paths'
import { longDate } from '~/shared/utils/format'

useSeoMeta({ title: 'Kursalarme | Stockify' })
const auth = useAuth()
const api = createApiClient(useApiBase())
const { unread } = useNotificationCount()
const alerts = shallowRef<PriceAlert[]>([])
const loading = ref(true)
const failed = ref(false)
const history = ref(false)
const dialog = ref<{ existing?: PriceAlert }>()
const selected = ref<PriceAlert>()
const removing = ref(false)
const deleteFailed = ref(false)
const activeCount = computed(() => alerts.value.filter((a) => !a.triggeredAt).length)
const visible = computed(() => alerts.value.filter((a) => !!a.triggeredAt === history.value))
let request = 0

async function load() {
  const current = ++request
  loading.value = true
  failed.value = false
  try {
    const data = await api('listPriceAlerts', {})
    if (current === request) alerts.value = data
  } catch (error) {
    if (current !== request) return
    if (authErrorStatus(error) === 401) return auth.invalidate()
    failed.value = true
  } finally {
    if (current === request) loading.value = false
  }
}

onMounted(load)
onBeforeUnmount(() => request++)
watch(unread, () => {
  if (!loading.value) void load()
})

function saved(alert: PriceAlert) {
  dialog.value = undefined
  history.value = !!alert.triggeredAt
  void load()
}

function confirmDelete(alarm: PriceAlert) {
  deleteFailed.value = false
  selected.value = alarm
}

async function remove() {
  if (!selected.value || removing.value) return
  removing.value = true
  deleteFailed.value = false
  try {
    await api('deletePriceAlert', { path: { alertId: selected.value.id } })
  } catch (error) {
    const status = authErrorStatus(error)
    if (status === 401) return auth.invalidate()
    if (status !== 404) {
      deleteFailed.value = true
      return
    }
  } finally {
    removing.value = false
  }
  selected.value = undefined
  void load()
}

function condition(alert: PriceAlert) {
  if (alert.rule === 'DRAWDOWN') return 'Rückgang ab ' + priceText(alert.threshold, '%')
  return (alert.rule === 'AT_OR_ABOVE' ? 'Kurs ≥ ' : 'Kurs ≤ ') + priceText(alert.threshold, alert.quote.currency)
}
function drawdownTarget(alert: PriceAlert) {
  const preview = alertPreview(alert.quote, alert.rule, alert.threshold)
  return preview && priceText(preview.target, alert.quote.currency)
}
</script>

<template>
  <div class="max-w-6xl">
    <header class="view-heading">
      <div>
        <h1>Kursalarme</h1>
        <p class="view-subtitle">
          Stockify prüft neue Schlusskurse und benachrichtigt dich einmal pro Alarm im
          <NuxtLink class="text-primary font-medium" :to="pagePaths.notifications">Postfach</NuxtLink>.
        </p>
      </div>
      <UButton icon="i-lucide-bell-plus" @click="dialog = {}">Kursalarm anlegen</UButton>
    </header>
    <section class="surface overflow-hidden" aria-label="Meine Kursalarme" :aria-busy="loading">
      <div class="flex items-center justify-between gap-2 border-b border-default p-4">
        <div class="choice-bar" role="group" aria-label="Nach Status filtern">
          <button type="button" :aria-pressed="!history" @click="history = false">
            Aktiv <span class="ml-1 tabular-nums">{{ activeCount }}</span>
          </button>
          <button type="button" :aria-pressed="history" @click="history = true">
            Ausgelöst <span class="ml-1 tabular-nums">{{ alerts.length - activeCount }}</span>
          </button>
        </div>
        <UButton
          color="neutral"
          variant="ghost"
          icon="i-lucide-refresh-cw"
          title="Aktualisieren"
          aria-label="Kursalarme aktualisieren"
          :loading="loading"
          @click="load"
        />
      </div>
      <div v-if="failed" class="empty-state" role="alert">
        <p>Kursalarme konnten nicht geladen werden.</p>
        <UButton class="mt-3" variant="outline" @click="load">Erneut laden</UButton>
      </div>
      <p v-else-if="loading && !alerts.length" class="empty-state" role="status">Kursalarme werden geladen …</p>
      <div v-else-if="!visible.length" class="empty-state py-14" role="status">
        <span class="mx-auto mb-4 grid size-12 place-items-center rounded-xl bg-violet-50 text-primary"
          ><UIcon name="i-lucide-bell-ring" class="size-6"
        /></span>
        <h2 class="text-base font-semibold text-highlighted">
          {{ history ? 'Noch keine ausgelösten Alarme' : 'Keine aktiven Kursalarme' }}
        </h2>
        <p class="mx-auto mt-2 max-w-md text-sm">
          {{
            history
              ? 'Sobald ein Kurs die Bedingung erfüllt, findest du den Alarm hier.'
              : 'Wähle ein Wertpapier und lege einen Zielkurs oder einen Rückgang vom 52-Wochen-Hoch fest.'
          }}
        </p>
      </div>
      <ul v-else class="divide-y divide-default">
        <li v-for="alarm in visible" :key="alarm.id" class="alarm">
          <div class="flex min-w-0 items-center gap-3">
            <span class="symbol-tile shrink-0" :class="{ 'opacity-60': history }"
              ><UIcon :name="alertRules[alarm.rule].icon" class="size-5"
            /></span>
            <div class="min-w-0">
              <NuxtLink
                :to="pagePaths.researchInstrument(alarm.instrumentId)"
                class="font-semibold wrap-anywhere hover:text-primary"
                >{{ alarm.name }}</NuxtLink
              >
              <p class="text-xs text-muted wrap-anywhere">{{ alarm.symbol }} · {{ alarm.quote.currency }}</p>
            </div>
          </div>
          <div class="text-sm wrap-anywhere">
            <div class="font-semibold">{{ condition(alarm) }}</div>
            <p v-if="alarm.rule === 'DRAWDOWN'" class="mt-1 text-xs text-muted">
              52-Wochen-Hoch<span v-if="alarm.quote.peak">
                · {{ priceText(alarm.quote.peak, alarm.quote.currency) }}</span
              >
              <span v-if="drawdownTarget(alarm)" class="block">Schwelle · {{ drawdownTarget(alarm) }}</span>
            </p>
          </div>
          <div class="text-sm wrap-anywhere">
            <template v-if="alarm.quote.date && alarm.quote.close">
              <div class="tabular-nums">{{ priceText(alarm.quote.close, alarm.quote.currency) }}</div>
              <p class="mt-1 text-xs text-muted">
                {{ history ? 'Auslösekurs' : 'Schlusskurs' }} vom {{ longDate(alarm.quote.date) }}
              </p>
            </template>
            <span v-else class="text-muted">Wartet auf Kurs</span>
          </div>
          <div class="flex flex-wrap items-center justify-end gap-1">
            <UButton
              color="neutral"
              size="sm"
              variant="outline"
              :icon="history ? 'i-lucide-bell-plus' : 'i-lucide-pencil'"
              @click="dialog = { existing: alarm }"
              >{{ history ? 'Neu anlegen' : 'Bearbeiten' }}</UButton
            >
            <UButton
              color="error"
              size="sm"
              variant="ghost"
              icon="i-lucide-trash-2"
              :aria-label="`Alarm für ${alarm.name} löschen`"
              title="Alarm löschen"
              @click="confirmDelete(alarm)"
            />
          </div>
        </li>
      </ul>
    </section>
    <PriceAlertDialog v-if="dialog" v-bind="dialog" @close="dialog = undefined" @saved="saved" />
    <UModal
      v-if="selected"
      open
      title="Kursalarm löschen?"
      :dismissible="!removing"
      :close="!removing"
      @update:open="!$event && (selected = undefined)"
    >
      <template #body>
        <p class="wrap-anywhere">
          <strong>{{ selected.name }}</strong> · {{ condition(selected) }}
        </p>
        <p class="mt-2 text-sm text-muted">Bereits zugestellte Nachrichten bleiben im Postfach.</p>
        <UAlert
          v-if="deleteFailed"
          class="mt-3"
          role="alert"
          color="error"
          title="Der Alarm konnte nicht gelöscht werden."
        />
      </template>
      <template #footer>
        <div class="flex w-full justify-end gap-2">
          <UButton color="neutral" variant="outline" :disabled="removing" @click="selected = undefined"
            >Abbrechen</UButton
          >
          <UButton color="error" :loading="removing" @click="remove">Löschen</UButton>
        </div>
      </template>
    </UModal>
  </div>
</template>

<style scoped>
.alarm {
  display: grid;
  align-items: center;
  grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr) minmax(0, 1fr) auto;
  padding: 18px 20px;
  gap: 16px;
}
@media (max-width: 1030px) {
  .alarm {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .alarm > :first-child,
  .alarm > :last-child {
    grid-column: 1/-1;
  }
}
</style>
