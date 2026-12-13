<script setup lang="ts">
import type { User } from '~/shared/api/generated/stockify'
import { createApiClient } from '~/shared/api/http'
import { authErrorStatus } from '~/features/auth/composables/useAuth'

useSeoMeta({ title: 'Benutzer verwalten | Stockify' })
const auth = useAuth()
const api = createApiClient(useApiBase())
const pageSize = 25
const offset = ref(0)
const users = shallowRef<User[]>([])
const more = ref(false)
const loading = ref(true)
const failed = ref(false)
const dialog = ref<{ user?: User; remove?: boolean }>()

async function load(start = offset.value) {
  loading.value = true
  failed.value = false
  try {
    const page = await api('listUsers', { query: { offset: start, limit: pageSize + 1 } })
    users.value = page.slice(0, pageSize)
    more.value = page.length > pageSize
    offset.value = start
  } catch (error) {
    if (authErrorStatus(error) === 401) return auth.invalidate()
    failed.value = true
  } finally {
    loading.value = false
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
      <p v-if="loading" role="status" class="empty-state">Konten werden geladen …</p>
      <div v-else-if="failed" role="alert" class="empty-state">
        <p>Konten konnten nicht geladen werden.</p>
        <UButton class="mt-3" variant="outline" @click="load()">Erneut laden</UButton>
      </div>
      <template v-else>
        <ul class="divide-y divide-default">
          <li v-for="user in users" :key="user.id" class="flex flex-wrap items-center justify-between gap-3 px-5 py-4">
            <div class="min-w-0">
              <p class="font-medium wrap-anywhere">{{ user.email }}</p>
              <p class="text-sm text-muted">{{ user.role === 'ADMIN' ? 'Administrator' : 'Benutzer' }}</p>
            </div>
            <span v-if="user.id === auth.user.value?.id" class="tag">Dein Konto</span>
            <div v-else class="flex gap-2">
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
    <AdminUserDialog v-if="dialog" v-bind="dialog" @close="dialog = undefined" @saved="saved" />
  </div>
</template>
