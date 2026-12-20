<script setup lang="ts">
import type { NotificationType, User } from '~/shared/api/generated/stockify'
import { createApiClient } from '~/shared/api/http'
import { authErrorStatus } from '~/features/auth/composables/useAuth'
import { notificationTypes } from '../utils/types'

const props = defineProps<{ recipient: User }>()
const emit = defineEmits<{ close: [] }>()
const auth = useAuth()
const { refreshCount } = useNotificationCount()
const api = createApiClient(useApiBase())
const toast = useToast()
const type = ref<NotificationType>('MESSAGE')
const types = Object.entries(notificationTypes).map(([value, { label, icon }]) => ({ value, label, icon }))
const title = ref('')
const body = ref('')
const busy = ref(false)
const issue = ref('')
const valid = computed(() => !!title.value.trim() && !!body.value.trim())

async function send() {
  if (busy.value || !valid.value) return
  issue.value = ''
  busy.value = true
  try {
    await api('sendNotification', {
      path: { userId: props.recipient.id },
      body: { type: type.value, title: title.value.trim(), body: body.value.trim() },
    })
    if (props.recipient.id === auth.user.value?.id) void refreshCount()
    toast.add({ title: 'Nachricht im Postfach zugestellt', color: 'success' })
    emit('close')
  } catch (error) {
    const status = authErrorStatus(error)
    if (status === 401) return auth.invalidate()
    if (status === 404) issue.value = 'Das Konto existiert nicht mehr.'
    else if (status === 400) issue.value = 'Bitte prüfe Betreff und Nachricht.'
    else issue.value = 'Die Zustellung konnte nicht bestätigt werden.'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <UModal open title="Nachricht senden" :close="!busy" :dismissible="!busy" @update:open="!$event && emit('close')">
    <template #body>
      <form class="grid min-w-0 gap-4" @submit.prevent="send">
        <p class="text-sm wrap-anywhere">
          Ins Postfach von <strong>{{ recipient.email }}</strong>
        </p>
        <UFormField label="Nachrichtentyp" name="type">
          <USelect v-model="type" :items="types" class="w-full" :disabled="busy" />
        </UFormField>
        <UFormField label="Betreff" name="title">
          <UInput v-model="title" class="w-full" required autofocus maxlength="160" :disabled="busy" />
        </UFormField>
        <UFormField label="Nachricht" name="body" :hint="`${body.length} / 4000`">
          <UTextarea v-model="body" class="w-full" required :rows="6" maxlength="4000" :disabled="busy" />
        </UFormField>
        <UAlert v-if="issue" color="error" role="alert" :description="issue" />
        <div class="flex flex-wrap justify-end gap-2">
          <UButton type="button" color="neutral" variant="outline" :disabled="busy" @click="emit('close')"
            >Abbrechen</UButton
          >
          <UButton type="submit" icon="i-lucide-send" :loading="busy" :disabled="!valid">Senden</UButton>
        </div>
      </form>
    </template>
  </UModal>
</template>
