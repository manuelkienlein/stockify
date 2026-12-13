<script setup lang="ts">
import type { AccessToken } from '~/shared/api/generated/stockify'
import { createApiClient } from '~/shared/api/http'
import { authErrorStatus } from '~/features/auth/composables/useAuth'
import { keyExpiry, keyList, type KeyFilter } from '~/features/auth/utils/api-keys'

useSeoMeta({ title: 'API-Schlüssel | Stockify' })
const auth = useAuth()
const api = createApiClient(useApiBase())
const toast = useToast()
const keys = shallowRef<AccessToken[]>([])
const loading = ref(true)
const failed = ref(false)
const createOpen = ref(false)
const selected = ref<AccessToken>()
const revoking = ref(false)
const revokeError = ref(false)
const search = ref('')
const filter = ref<KeyFilter>('all')
const now = ref(Date.now())
const list = computed(() => keyList(keys.value, now.value, filter.value, search.value))
const expiredSelection = computed(() => selected.value && keyExpiry(selected.value) <= now.value)
const filters = [
  { id: 'all', label: 'Alle' },
  { id: 'active', label: 'Aktiv' },
  { id: 'expired', label: 'Abgelaufen' },
] as const
const date = new Intl.DateTimeFormat('de-DE', { day: '2-digit', month: 'short', year: 'numeric' })
const time = new Intl.DateTimeFormat('de-DE', { timeStyle: 'short' })

// Only wake up when the next key expires. Long delays exceed the browser timer range.
watch([keys, now], ([items, current], _, onCleanup) => {
  const next = items.reduce((soonest, item) => {
    const expiry = keyExpiry(item)
    return expiry > current ? Math.min(soonest, expiry) : soonest
  }, Infinity)
  if (!Number.isFinite(next)) return
  const timer = window.setTimeout(
    () => {
      now.value = Date.now()
    },
    Math.min(next - Date.now(), 2_147_483_647),
  )
  onCleanup(() => window.clearTimeout(timer))
})

async function load() {
  loading.value = true
  failed.value = false
  try {
    keys.value = await api('listAccessTokens', {})
    now.value = Date.now()
  } catch (error) {
    if (authErrorStatus(error) === 401) return auth.invalidate()
    failed.value = true
  } finally {
    loading.value = false
  }
}
onMounted(load)

function resetFilters() {
  filter.value = 'all'
  search.value = ''
}

function created(token: AccessToken) {
  resetFilters()
  keys.value = [token, ...keys.value]
}

function confirmRemoval(token: AccessToken) {
  selected.value = token
  revokeError.value = false
}

async function remove() {
  if (revoking.value || !selected.value) return
  const tokenId = selected.value.id
  revoking.value = true
  revokeError.value = false
  try {
    await api('revokeAccessToken', { path: { tokenId } })
    toast.add({ title: expiredSelection.value ? 'Eintrag entfernt' : 'API-Schlüssel widerrufen', color: 'success' })
  } catch (error) {
    const status = authErrorStatus(error)
    if (status === 401) return auth.invalidate()
    if (status !== 404) {
      revokeError.value = true
      return
    }
    toast.add({ title: 'Dieser Schlüssel wurde bereits entfernt.', color: 'info' })
  } finally {
    revoking.value = false
  }
  keys.value = keys.value.filter((key) => key.id !== tokenId)
  selected.value = undefined
  if (!keys.value.length) resetFilters()
}
</script>

<template>
  <div class="max-w-6xl">
    <header class="view-heading">
      <div>
        <h1>API-Schlüssel</h1>
        <p class="view-subtitle">Verwalte den Zugriff externer Anwendungen auf dein Stockify-Konto.</p>
      </div>
      <UButton icon="i-lucide-plus" class="shrink-0" :disabled="loading || failed" @click="createOpen = true"
        >Schlüssel erstellen</UButton
      >
    </header>

    <section class="surface key-list overflow-hidden" aria-label="Meine API-Schlüssel" :aria-busy="loading">
      <div v-if="keys.length" class="flex flex-wrap items-center justify-between gap-3 p-4">
        <div class="choice-bar" role="group" aria-label="Nach Status filtern">
          <button
            v-for="item in filters"
            :key="item.id"
            type="button"
            :aria-pressed="filter === item.id"
            @click="filter = item.id"
          >
            {{ item.label }} <span class="ml-1 tabular-nums">{{ list.counts[item.id] }}</span>
          </button>
        </div>
        <div class="flex gap-2 max-sm:w-full">
          <UInput
            v-model="search"
            type="search"
            class="min-w-0 flex-1"
            icon="i-lucide-search"
            placeholder="Name oder ID suchen"
            aria-label="Name oder ID suchen"
          />
          <UButton
            variant="outline"
            color="neutral"
            icon="i-lucide-refresh-cw"
            aria-label="Schlüssel neu laden"
            title="Neu laden"
            :loading="loading"
            @click="load"
          />
        </div>
      </div>
      <div v-if="loading" role="status" class="empty-state">Schlüssel werden geladen …</div>
      <div v-else-if="failed" class="empty-state" role="alert">
        <p>Die API-Schlüssel konnten nicht geladen werden.</p>
        <UButton class="mt-3" variant="outline" @click="load">Erneut laden</UButton>
      </div>
      <div v-else-if="!keys.length" class="empty-state py-14">
        <span class="mx-auto mb-4 grid size-12 place-items-center rounded-xl bg-violet-50 text-primary"
          ><UIcon name="i-lucide-key-round" class="size-6"
        /></span>
        <h2 class="text-base font-semibold text-highlighted">Noch keine API-Schlüssel</h2>
        <p class="mx-auto mt-2 max-w-md text-sm">
          Erstelle pro Anwendung einen Schlüssel. So kannst du den Zugriff später für jede Anwendung einzeln beenden.
        </p>
        <UButton variant="link" class="mt-2" icon="i-lucide-refresh-cw" @click="load">Neu laden</UButton>
      </div>
      <div v-else-if="!list.visible.length" class="empty-state" role="status">
        <p>Keine passenden Schlüssel gefunden.</p>
        <UButton class="mt-2" variant="link" @click="resetFilters">Alle Schlüssel anzeigen</UButton>
      </div>
      <table v-else class="data-table key-table">
        <thead>
          <tr>
            <th scope="col">Schlüssel</th>
            <th scope="col">Status</th>
            <th scope="col">Rolle</th>
            <th scope="col">Erstellt am</th>
            <th scope="col">Gültig bis</th>
            <th scope="col"><span class="sr-only">Aktionen</span></th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="{ key, expired } in list.visible" :key="key.id">
            <th scope="row">
              <div class="flex items-center gap-3">
                <span
                  class="grid size-9 shrink-0 place-items-center rounded-lg"
                  :class="expired ? 'bg-muted text-muted' : 'bg-violet-50 text-primary'"
                >
                  <UIcon name="i-lucide-key-round" class="size-4.5" />
                </span>
                <div class="min-w-0">
                  <div class="font-semibold wrap-anywhere">{{ key.name }}</div>
                  <span :title="key.id" class="text-xs font-normal text-muted"
                    >ID <code>{{ key.id.slice(0, 8) }}</code></span
                  >
                </div>
              </div>
            </th>
            <td>
              <span
                class="inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-medium"
                :class="expired ? 'bg-slate-100 text-slate-600' : 'bg-emerald-50 text-emerald-800'"
              >
                <UIcon :name="expired ? 'i-lucide-clock' : 'i-lucide-circle-check'" class="size-3.5" />
                {{ expired ? 'Abgelaufen' : 'Aktiv' }}
              </span>
            </td>
            <td class="key-role">
              <span class="inline-flex items-center gap-1.5">
                <UIcon
                  :name="key.role === 'ADMIN' ? 'i-lucide-shield-check' : 'i-lucide-user-round'"
                  class="size-4 text-muted"
                />
                {{ key.role === 'ADMIN' ? 'Administrator' : 'Benutzer' }}
              </span>
            </td>
            <td>
              <span class="mobile-label">Erstellt am</span>
              <time :datetime="key.createdAt"
                >{{ date.format(new Date(key.createdAt)) }}
                <span class="block text-xs text-muted">{{ time.format(new Date(key.createdAt)) }} Uhr</span>
              </time>
            </td>
            <td>
              <span class="mobile-label">Gültig bis</span>
              <time v-if="key.expiresAt" :datetime="key.expiresAt"
                >{{ date.format(new Date(key.expiresAt)) }}
                <span class="block text-xs text-muted">{{ time.format(new Date(key.expiresAt)) }} Uhr</span>
              </time>
              <span v-else class="inline-flex items-center gap-1.5">
                <UIcon name="i-lucide-infinity" class="size-4 text-muted" />Unbegrenzt
              </span>
            </td>
            <td class="text-right">
              <UButton
                :color="expired ? 'neutral' : 'error'"
                variant="ghost"
                size="sm"
                :icon="expired ? 'i-lucide-trash-2' : 'i-lucide-ban'"
                :aria-label="`${key.name} (ID ${key.id.slice(0, 8)}) ${expired ? 'entfernen' : 'widerrufen'}`"
                @click="confirmRemoval(key)"
                >{{ expired ? 'Entfernen' : 'Widerrufen' }}</UButton
              >
            </td>
          </tr>
        </tbody>
      </table>
    </section>

    <ApiKeyCreate v-if="createOpen" @created="created" @close="createOpen = false" />
    <UModal
      v-if="selected"
      open
      :title="expiredSelection ? 'Eintrag entfernen?' : 'API-Schlüssel widerrufen?'"
      :close="!revoking"
      :dismissible="!revoking"
      @update:open="!$event && (selected = undefined)"
    >
      <template #body>
        <p class="mb-2 text-sm wrap-anywhere">
          <strong>{{ selected.name }}</strong> · ID <code>{{ selected.id.slice(0, 8) }}</code>
        </p>
        <p class="text-sm">
          {{
            expiredSelection
              ? 'Dieser Schlüssel ist abgelaufen. Sein Eintrag wird dauerhaft aus der Liste entfernt.'
              : 'Anwendungen mit diesem Schlüssel verlieren sofort den Zugriff. Dieser Schritt lässt sich nicht rückgängig machen.'
          }}
        </p>
        <UAlert
          v-if="revokeError"
          role="alert"
          class="mt-3"
          color="error"
          variant="subtle"
          description="Aktion fehlgeschlagen. Bitte versuche es erneut."
        />
        <div class="mt-5 flex flex-wrap justify-end gap-2">
          <UButton color="neutral" variant="outline" :disabled="revoking" @click="selected = undefined"
            >Abbrechen</UButton
          >
          <UButton color="error" :loading="revoking" @click="remove">{{
            expiredSelection ? 'Eintrag entfernen' : 'Schlüssel widerrufen'
          }}</UButton>
        </div>
      </template>
    </UModal>
  </div>
</template>

<style scoped>
.key-list {
  container-type: inline-size;
}
.key-table th[scope='row'] {
  background: transparent;
  white-space: normal;
  color: var(--ink);
  font-size: 14px;
  max-width: 20rem;
}
.key-table tbody tr:last-child th {
  border-bottom: none;
}
.key-table td {
  white-space: nowrap;
}
.mobile-label {
  display: none;
}
@container (max-width: 820px) {
  .key-table,
  .key-table tbody {
    display: block;
  }
  .key-table thead {
    position: absolute;
    width: 1px;
    height: 1px;
    overflow: hidden;
    clip-path: inset(50%);
  }
  .key-table tr {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    align-items: center;
    gap: 16px;
    border-top: 1px solid var(--line);
    padding: 16px;
  }
  .key-table :is(td, th[scope='row']) {
    padding: 0;
    border: 0;
    max-width: none;
  }
  .key-table .key-role {
    white-space: normal;
  }
  .key-table td:last-child {
    grid-area: 2 / 2;
  }
  .key-table td:nth-child(2),
  .key-table td:nth-child(5) {
    text-align: right;
  }
  .mobile-label {
    display: block;
    font-size: 12px;
    color: var(--muted);
    margin-bottom: 3px;
  }
}
</style>
