<script setup lang="ts">
import type { Role, User } from '~/shared/api/generated/stockify'
import { createApiClient } from '~/shared/api/http'
import { authErrorStatus } from '~/features/auth/composables/useAuth'

const props = defineProps<{ user?: User; remove?: boolean }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const api = createApiClient(useApiBase())
const auth = useAuth()
const toast = useToast()
const title = props.remove ? 'Benutzer löschen?' : props.user ? 'Benutzer bearbeiten' : 'Benutzer anlegen'
const roles = [
  { label: 'Benutzer', value: 'USER' },
  { label: 'Administrator', value: 'ADMIN' },
] as const
const email = ref(props.user?.email ?? '')
const role = ref<Role>(props.user?.role ?? 'USER')
const password = ref('')
const busy = ref(false)
const issue = ref('')
const unchanged = computed(
  () => !props.remove && props.user?.email === email.value.trim().toLowerCase() && props.user.role === role.value,
)

async function submit() {
  if (busy.value || unchanged.value) return
  issue.value = ''
  busy.value = true
  const body = { email: email.value.trim(), role: role.value }
  try {
    if (props.user) {
      const path = { userId: props.user.id }
      if (props.remove) await api('deleteUser', { path })
      else await api('replaceUser', { path, body })
    } else {
      await api('createUser', { body: { ...body, password: password.value } })
    }
    toast.add({
      title: props.remove ? 'Benutzer gelöscht' : props.user ? 'Änderungen gespeichert' : 'Benutzer angelegt',
      color: 'success',
    })
    emit('saved')
  } catch (error) {
    const status = authErrorStatus(error)
    if (status === 401) return auth.invalidate()
    if (status === 409) {
      issue.value = props.remove
        ? 'Dieses Konto hat noch Daten oder wird im Verlauf benötigt. Es kann nicht gelöscht werden.'
        : 'Diese E-Mail-Adresse ist bereits registriert.'
    } else if (status === 404) issue.value = 'Das Konto existiert nicht mehr.'
    else if (status === 400) issue.value = 'Bitte prüfe deine Eingaben.'
    else issue.value = 'Die Änderung ist fehlgeschlagen. Bitte versuche es erneut.'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <UModal open :title="title" :close="!busy" :dismissible="!busy" @update:open="!$event && emit('close')">
    <template #body>
      <form class="grid gap-5" @submit.prevent="submit">
        <p v-if="remove" class="text-sm wrap-anywhere">
          Das Konto <strong>{{ user?.email }}</strong> mit seinem Postfach und seinem leeren Standarddepot wird
          dauerhaft gelöscht. Nur ungenutzte Konten lassen sich löschen.
        </p>
        <template v-else>
          <UFormField label="E-Mail-Adresse" name="email">
            <UInput
              v-model="email"
              type="email"
              autocomplete="off"
              required
              autofocus
              maxlength="254"
              class="w-full"
              :disabled="busy"
            />
          </UFormField>
          <UFormField v-if="!user" label="Passwort" name="password" hint="12 bis 128 Zeichen">
            <UInput
              v-model="password"
              type="password"
              autocomplete="new-password"
              required
              minlength="12"
              maxlength="128"
              class="w-full"
              :disabled="busy"
            />
          </UFormField>
          <URadioGroup v-model="role" legend="Rolle" orientation="horizontal" :items="[...roles]" :disabled="busy" />
          <p v-if="role === 'ADMIN' && user?.role !== 'ADMIN'" class="text-sm text-muted">
            Administratoren können andere Konten verwalten, Adminrechte vergeben und gemeinsame Marktdaten ändern.
          </p>
          <UAlert
            v-if="user && !unchanged"
            color="warning"
            variant="subtle"
            description="Beim Speichern werden alle Sitzungen und API-Schlüssel dieses Kontos ungültig."
          />
        </template>
        <UAlert v-if="issue" color="error" variant="subtle" role="alert" :description="issue" />
        <div class="flex flex-wrap justify-end gap-2">
          <UButton type="button" color="neutral" variant="outline" :disabled="busy" @click="emit('close')"
            >Abbrechen</UButton
          >
          <UButton type="submit" :color="remove ? 'error' : 'primary'" :loading="busy" :disabled="unchanged">
            {{ remove ? 'Benutzer löschen' : user ? 'Speichern' : 'Benutzer anlegen' }}
          </UButton>
        </div>
      </form>
    </template>
  </UModal>
</template>
