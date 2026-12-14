<script setup lang="ts">
import type { AccessToken, TokenLifetime } from '~/shared/api/generated/stockify'
import { createApiClient } from '~/shared/api/http'
import { authErrorStatus } from '~/features/auth/composables/useAuth'
import { estimatedExpiry, keyLifetimes, keyRole } from '~/features/auth/utils/api-keys'

const emit = defineEmits<{ created: [token: AccessToken]; close: [] }>()
const auth = useAuth()
const api = createApiClient(useApiBase())
const name = ref('')
const adminRequested = ref(false)
const role = computed(() => keyRole(auth.user.value?.role, adminRequested.value))
const lifetime = ref<TokenLifetime>('P30D')
const token = ref<AccessToken>()
const expiry = computed(() => estimatedExpiry(lifetime.value, new Date()))
const expiryFormat = new Intl.DateTimeFormat('de-DE', { dateStyle: 'medium', timeStyle: 'short' })
const creating = ref(false)
const issue = ref('')
const secret = ref('')
const copied = ref(false)
const secretField = ref<HTMLInputElement>()

async function create() {
  if (creating.value || secret.value) return
  issue.value = ''
  if (!name.value.trim()) {
    issue.value = 'Gib dem Schlüssel einen Namen.'
    return
  }
  creating.value = true
  try {
    const issued = await api('createAccessToken', {
      body: { name: name.value.trim(), role: role.value, lifetime: lifetime.value },
    })
    token.value = issued.token
    secret.value = issued.secret
    emit('created', issued.token)
    await nextTick()
    secretField.value?.focus()
  } catch (error) {
    const status = authErrorStatus(error)
    if (status === 401) return auth.invalidate()
    if (status === 403) issue.value = 'Dir fehlt die Berechtigung für diesen Zugriff.'
    else if (status === 400) issue.value = 'Prüfe den Namen und die Laufzeit des Schlüssels.'
    else issue.value = 'Keine Bestätigung erhalten. Prüfe die Schlüsselliste vor einem weiteren Versuch.'
  } finally {
    creating.value = false
  }
}

async function copy() {
  issue.value = ''
  try {
    await navigator.clipboard.writeText(secret.value)
    copied.value = true
  } catch {
    copied.value = false
    secretField.value?.select()
    issue.value = 'Bitte kopiere den markierten Schlüssel manuell.'
  }
}
</script>

<template>
  <UModal
    open
    :title="secret ? 'API-Schlüssel erstellt' : 'API-Schlüssel erstellen'"
    :ui="secret ? { content: 'max-w-xl' } : undefined"
    :dismissible="!creating && !secret"
    :close="!creating && !secret"
    @update:open="!$event && emit('close')"
  >
    <template #body>
      <div v-if="secret" class="grid gap-4">
        <p class="text-sm wrap-anywhere" role="status">
          Kopiere den Schlüssel für <strong>{{ name.trim() }}</strong> jetzt und bewahre ihn sicher auf. Du kannst ihn
          nur einmal sehen.
        </p>
        <p v-if="token" class="text-sm text-muted">
          {{ token.role === 'ADMIN' ? 'Administrator' : 'Benutzer' }} ·
          {{
            token.expiresAt
              ? 'Gültig bis ' + expiryFormat.format(new Date(token.expiresAt)) + ' Uhr'
              : 'Unbegrenzt gültig'
          }}
        </p>
        <input
          ref="secretField"
          type="text"
          readonly
          aria-label="Neuer API-Schlüssel"
          :value="secret"
          spellcheck="false"
          autocomplete="off"
          class="w-full min-w-0 rounded-md border border-default bg-muted p-3 font-mono text-sm"
        />
        <p v-if="issue" class="text-sm text-muted" role="alert">{{ issue }}</p>
        <div class="flex flex-wrap justify-end gap-2">
          <UButton variant="outline" color="neutral" :icon="copied ? 'i-lucide-check' : 'i-lucide-copy'" @click="copy">
            {{ copied ? 'Kopiert' : 'Kopieren' }}
          </UButton>
          <UButton @click="emit('close')">Fertig</UButton>
        </div>
      </div>
      <form v-else class="grid gap-5" @submit.prevent="create">
        <UFormField label="Name" name="name">
          <UInput
            v-model="name"
            autofocus
            required
            maxlength="80"
            placeholder="z. B. Monatsbericht"
            class="w-full"
            :disabled="creating"
          />
        </UFormField>
        <UFormField label="Laufzeit" name="lifetime">
          <USelect v-model="lifetime" :items="keyLifetimes" class="w-full" :disabled="creating" />
          <p v-if="expiry" class="mt-1.5 text-sm text-muted">
            Voraussichtlich gültig bis {{ expiryFormat.format(expiry) }} Uhr (Ortszeit).
          </p>
          <p v-else class="mt-1.5 text-sm text-muted">
            Dieser Schlüssel läuft nicht automatisch ab. Du kannst ihn jederzeit widerrufen.
          </p>
        </UFormField>
        <section class="rounded-lg border border-default p-4 text-sm">
          <h3 class="flex items-center gap-2 font-semibold">
            <UIcon
              :name="role === 'ADMIN' ? 'i-lucide-shield-check' : 'i-lucide-user-round'"
              class="size-4 text-primary"
            />
            {{ role === 'ADMIN' ? 'Administrator' : 'Benutzer' }}
          </h3>
          <p class="mt-1 text-muted">
            Der Schlüssel kann deine Depots lesen und bearbeiten sowie Katalogdaten abrufen.
          </p>
          <UCheckbox
            v-if="auth.user.value?.role === 'ADMIN'"
            v-model="adminRequested"
            class="mt-4 border-t border-default pt-4"
            label="Adminrechte erteilen"
            description="Erlaubt zusätzlich die Verwaltung von Konten, Rollen, Instrumenten und Marktdaten."
            :disabled="creating"
          />
        </section>
        <UAlert v-if="issue" role="alert" color="error" variant="subtle" :description="issue" />
        <div class="flex flex-wrap justify-end gap-2">
          <UButton type="button" color="neutral" variant="outline" :disabled="creating" @click="emit('close')"
            >Abbrechen</UButton
          >
          <UButton type="submit" :loading="creating">{{
            role === 'ADMIN' ? 'Admin-Schlüssel erstellen' : 'Schlüssel erstellen'
          }}</UButton>
        </div>
      </form>
    </template>
  </UModal>
</template>
