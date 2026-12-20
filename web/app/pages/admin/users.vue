<script setup lang="ts">
import SendNotificationDialog from '~/features/notifications/components/SendNotificationDialog.vue'
import type { User, Role } from '~/shared/api/generated/stockify'
import { createApiClient } from '~/shared/api/http'
import { authErrorStatus } from '~/features/auth/composables/useAuth'

useSeoMeta({ title: 'Benutzer verwalten | Stockify' })
const auth = useAuth()
const api = createApiClient(useApiBase())
const search = ref('')
const role = ref<Role | 'all'>('all')
const roles = [
  { label: 'Alle Rollen', value: 'all' },
  { label: 'Administrator', value: 'ADMIN' },
  { label: 'Benutzer', value: 'USER' },
]
function resetFilters() {
  search.value = ''
  role.value = 'all'
}
let request = 0
watch([search, role], (_, __, onCleanup) => {
  request++
  loading.value = true
  offset.value = 0
  const timer = setTimeout(() => load(0), 200)
  onCleanup(() => clearTimeout(timer))
})
const pageSize = 25
const offset = ref(0)
const users = shallowRef<User[]>([])
const more = ref(false)
const loading = ref(true)
const failed = ref(false)
const recipient = ref<User>()
const dialog = ref<{ user?: User; remove?: boolean }>()

async function load(start = offset.value) {
  const current = ++request
  loading.value = true
  failed.value = false
  try {
    const page = await api('listUsers', {
      query: {
        offset: start,
        limit: pageSize + 1,
        q: search.value.trim() || undefined,
        role: role.value === 'all' ? undefined : role.value,
      },
    })
    if (current !== request) return
    users.value = page.slice(0, pageSize)
    more.value = page.length > pageSize
    offset.value = start
  } catch (error) {
    if (current !== request) return
    if (authErrorStatus(error) === 401) return auth.invalidate()
    failed.value = true
  } finally {
    if (current === request) loading.value = false
  }
}
onMounted(() => load())

function saved() {
  const lastOnPage = dialog.value?.remove && users.value.length === 1 && !more.value
  dialog.value = undefined
  void load(lastOnPage ? Math.max(0, offset.value - pageSize) : offset.value)
}
</script>

<template>
  <div class="max-w-5xl">
    <header class="view-heading">
      <div>
        <h1>Benutzer</h1>
        <p class="view-subtitle">Verwalte Konten und Rollen. Die Depots bleiben privat.</p>
      </div>
      <UButton icon="i-lucide-user-plus" :disabled="loading || failed" @click="dialog = {}">Benutzer anlegen</UButton>
    </header>
    <section class="surface" aria-label="Benutzerkonten">
      <div class="flex flex-wrap gap-2 border-b border-default p-4">
        <UInput
          v-model="search"
          aria-label="Alle Konten nach E-Mail durchsuchen"
          type="search"
          maxlength="320"
          placeholder="E-Mail suchen"
          icon="i-lucide-search"
          class="w-full sm:w-72"
        />
        <USelect v-model="role" :items="roles" aria-label="Nach Rolle filtern" />
        <UButton v-if="search || role !== 'all'" variant="ghost" color="neutral" @click="resetFilters"
          >Filter löschen</UButton
        >
      </div>
      <p v-if="loading" role="status" class="empty-state">Konten werden geladen …</p>
      <div v-else-if="failed" role="alert" class="empty-state">
        <p>Konten konnten nicht geladen werden.</p>
        <UButton class="mt-3" variant="outline" @click="load()">Erneut laden</UButton>
      </div>
      <template v-else>
        <p v-if="!users.length" class="empty-state" role="status">Keine Konten für diese Filter.</p>
        <ul v-else class="divide-y divide-default">
          <li v-for="user in users" :key="user.id" class="flex flex-wrap items-center justify-between gap-3 px-5 py-4">
            <div class="min-w-0">
              <p class="font-medium wrap-anywhere">{{ user.email }}</p>
              <p class="text-sm text-muted">{{ user.role === 'ADMIN' ? 'Administrator' : 'Benutzer' }}</p>
            </div>
            <div class="flex flex-wrap items-center gap-2">
              <span v-if="user.id === auth.user.value?.id" class="tag">Dein Konto</span>
              <UButton
                size="sm"
                color="neutral"
                variant="outline"
                icon="i-lucide-mail"
                :aria-label="`Nachricht an ${user.email} senden`"
                @click="recipient = user"
                >Nachricht</UButton
              >
              <template v-if="user.id !== auth.user.value?.id">
                <UButton
                  size="sm"
                  color="neutral"
                  variant="outline"
                  icon="i-lucide-pencil"
                  :aria-label="`${user.email} bearbeiten`"
                  @click="dialog = { user }"
                  >Bearbeiten</UButton
                >
                <UButton
                  size="sm"
                  color="error"
                  variant="ghost"
                  icon="i-lucide-trash-2"
                  :aria-label="`${user.email} löschen`"
                  @click="dialog = { user, remove: true }"
                  >Löschen</UButton
                >
              </template>
            </div>
          </li>
        </ul>
        <div v-if="offset || more" class="flex items-center justify-between border-t border-default p-4">
          <UButton color="neutral" variant="outline" :disabled="!offset" @click="load(offset - pageSize)"
            >Zurück</UButton
          >
          <span class="text-sm text-muted">Seite {{ offset / pageSize + 1 }}</span>
          <UButton color="neutral" variant="outline" :disabled="!more" @click="load(offset + pageSize)">Weiter</UButton>
        </div>
      </template>
    </section>
    <SendNotificationDialog v-if="recipient" :recipient="recipient" @close="recipient = undefined" />
    <AdminUserDialog v-if="dialog" v-bind="dialog" @close="dialog = undefined" @saved="saved" />
  </div>
</template>
