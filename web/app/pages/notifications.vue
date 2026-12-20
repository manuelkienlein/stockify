<script setup lang="ts">
import type { Notification } from '~/shared/api/generated/stockify'
import { createApiClient } from '~/shared/api/http'
import { authErrorStatus } from '~/features/auth/composables/useAuth'
import { notificationStyle } from '~/features/notifications/utils/types'

useSeoMeta({ title: 'Postfach | Stockify' })
const api = createApiClient(useApiBase())
const auth = useAuth()
const toast = useToast()
const { unread, refreshCount } = useNotificationCount()
const pageSize = 20
const date = new Intl.DateTimeFormat('de-DE', { dateStyle: 'medium', timeStyle: 'short' })
const unreadOnly = ref(false)
const messages = shallowRef<Notification[]>([])
const offset = ref(0)
const more = ref(false)
const loading = ref(true)
const failed = ref(false)
const saving = ref(false)
const selected = ref<Notification>()
let request = 0

async function load(start = offset.value) {
  const current = ++request
  loading.value = true
  failed.value = false
  try {
    const page = await api('listNotifications', {
      query: { unreadOnly: unreadOnly.value, limit: pageSize + 1, offset: start },
    })
    if (request !== current) return
    if (!page.length && start) return await load(0)
    messages.value = page.slice(0, pageSize)
    offset.value = start
    more.value = page.length > pageSize
  } catch (error) {
    if (request !== current) return
    if (authErrorStatus(error) === 401) return auth.invalidate()
    failed.value = true
  } finally {
    if (request === current) loading.value = false
  }
}

let refreshing = false
async function refresh() {
  refreshing = true
  try {
    await Promise.all([load(), refreshCount()])
  } finally {
    refreshing = false
  }
}

onMounted(refresh)
onBeforeUnmount(() => request++)
watch(unreadOnly, () => load(0))
watch(unread, () => {
  if (!refreshing && !saving.value && !loading.value) void load()
})

async function change(action: () => Promise<void>) {
  if (saving.value) return
  saving.value = true
  try {
    await action()
    selected.value = undefined
    await refresh()
  } catch (error) {
    const status = authErrorStatus(error)
    if (status === 401) return auth.invalidate()
    if (status === 404) {
      selected.value = undefined
      await refresh()
    } else {
      toast.add({ title: 'Die Änderung konnte nicht gespeichert werden.', color: 'error' })
    }
  } finally {
    saving.value = false
  }
}

function toggleRead(message: Notification) {
  return change(() =>
    api('setNotificationRead', { path: { notificationId: message.id }, body: { read: !message.readAt } }),
  )
}

function remove() {
  const notificationId = selected.value?.id
  if (notificationId) void change(() => api('deleteNotification', { path: { notificationId } }))
}
</script>

<template>
  <div class="max-w-5xl">
    <header class="view-heading">
      <div>
        <h1>Postfach</h1>
        <p class="view-subtitle">Deine persönlichen Nachrichten und Systemhinweise.</p>
      </div>
      <UButton
        v-if="unread || messages.some((message) => !message.readAt)"
        color="neutral"
        variant="outline"
        icon="i-lucide-check-check"
        :disabled="saving || loading || failed"
        @click="change(() => api('markAllNotificationsRead', {}))"
        >Alle als gelesen markieren</UButton
      >
    </header>

    <section class="surface overflow-hidden" aria-label="Nachrichten" :aria-busy="loading || saving">
      <div class="flex items-center justify-between gap-2 border-b border-default p-4">
        <div class="choice-bar" role="group" aria-label="Nach Lesestatus filtern">
          <button type="button" :aria-pressed="!unreadOnly" :disabled="saving" @click="unreadOnly = false">Alle</button>
          <button type="button" :aria-pressed="unreadOnly" :disabled="saving" @click="unreadOnly = true">
            Ungelesen <span v-if="unread !== null" class="ml-1 tabular-nums">{{ unread }}</span>
          </button>
        </div>
        <UButton
          variant="ghost"
          color="neutral"
          icon="i-lucide-refresh-cw"
          aria-label="Postfach aktualisieren"
          title="Aktualisieren"
          :loading="loading"
          :disabled="saving"
          @click="refresh"
        />
      </div>
      <div v-if="failed" class="empty-state" role="alert">
        <p>Deine Nachrichten konnten nicht geladen werden.</p>
        <UButton class="mt-3" variant="outline" @click="refresh">Erneut laden</UButton>
      </div>
      <div v-else-if="loading && !messages.length" class="empty-state" role="status">Postfach wird geladen …</div>
      <div v-else-if="!messages.length" class="empty-state py-14" role="status">
        <span class="mx-auto mb-4 grid size-12 place-items-center rounded-xl bg-violet-50 text-primary">
          <UIcon :name="unreadOnly ? 'i-lucide-mail-check' : 'i-lucide-inbox'" class="size-6" />
        </span>
        <h2 class="text-base font-semibold text-highlighted">
          {{ unreadOnly ? 'Alles gelesen' : 'Dein Postfach ist leer' }}
        </h2>
        <UButton v-if="unreadOnly" class="mt-2" variant="link" @click="unreadOnly = false"
          >Alle Nachrichten anzeigen</UButton
        >
        <p v-else class="mt-2 text-sm">Neue Nachrichten erscheinen hier automatisch.</p>
      </div>
      <ul v-else class="divide-y divide-default">
        <li
          v-for="message in messages"
          :key="message.id"
          class="message"
          :class="{ 'message--unread': !message.readAt }"
        >
          <span class="symbol-tile" :style="{ '--asset-color': notificationStyle(message.type).color }">
            <UIcon :name="notificationStyle(message.type).icon" class="size-5" />
          </span>
          <div class="min-w-0">
            <div class="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-muted">
              <span class="font-medium">{{ notificationStyle(message.type).label }}</span>
              <time :datetime="message.createdAt">{{ date.format(new Date(message.createdAt)) }}</time>
              <span v-if="!message.readAt" class="font-semibold text-primary">Ungelesen</span>
            </div>
            <h2 class="mt-1 wrap-anywhere" :class="message.readAt ? 'font-medium' : 'font-semibold'">
              {{ message.title }}
            </h2>
            <p class="mt-1 text-sm leading-relaxed whitespace-pre-wrap text-toned wrap-anywhere">{{ message.body }}</p>
          </div>
          <div class="message-actions">
            <UButton
              color="neutral"
              variant="ghost"
              size="sm"
              :icon="message.readAt ? 'i-lucide-mail' : 'i-lucide-mail-open'"
              :title="message.readAt ? 'Als ungelesen markieren' : 'Als gelesen markieren'"
              :aria-label="`${message.title} als ${message.readAt ? 'ungelesen' : 'gelesen'} markieren`"
              :disabled="saving || loading"
              @click="toggleRead(message)"
            />
            <UButton
              color="error"
              variant="ghost"
              size="sm"
              icon="i-lucide-trash-2"
              title="Löschen"
              :aria-label="`${message.title} löschen`"
              :disabled="saving || loading"
              @click="selected = message"
            />
          </div>
        </li>
      </ul>
      <div v-if="!failed && (offset || more)" class="flex items-center justify-between border-t border-default p-4">
        <UButton
          color="neutral"
          variant="outline"
          :disabled="loading || saving || !offset"
          @click="load(offset - pageSize)"
          >Zurück</UButton
        >
        <span class="text-sm text-muted">Seite {{ offset / pageSize + 1 }}</span>
        <UButton
          color="neutral"
          variant="outline"
          :disabled="loading || saving || !more"
          @click="load(offset + pageSize)"
          >Weiter</UButton
        >
      </div>
    </section>
    <UModal
      v-if="selected"
      open
      title="Nachricht löschen?"
      :dismissible="!saving"
      :close="!saving"
      @update:open="!$event && (selected = undefined)"
    >
      <template #body>
        <p class="wrap-anywhere">„{{ selected.title }}“ wird dauerhaft aus deinem Postfach entfernt.</p>
      </template>
      <template #footer>
        <div class="flex w-full justify-end gap-2">
          <UButton color="neutral" variant="outline" :disabled="saving" @click="selected = undefined"
            >Abbrechen</UButton
          >
          <UButton color="error" :loading="saving" @click="remove">Löschen</UButton>
        </div>
      </template>
    </UModal>
  </div>
</template>

<style scoped>
.message {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  gap: 14px;
  padding: 20px;
}
.message--unread {
  background: #faf9ff;
  box-shadow: inset 3px 0 var(--primary);
}
.message-actions {
  display: flex;
  gap: 4px;
  align-self: start;
}
@media (max-width: 600px) {
  .message {
    padding: 16px;
    grid-template-columns: auto minmax(0, 1fr);
    gap: 10px;
  }
  .message-actions {
    grid-column: 2;
    justify-self: end;
  }
}
</style>
