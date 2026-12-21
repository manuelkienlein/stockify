<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { authErrorStatus } from '~/features/auth/composables/useAuth'

useSeoMeta({ title: 'Konto & Sicherheit | Stockify' })
const auth = useAuth()
const toast = useToast()
const currentPassword = ref('')
const newPassword = ref('')
const confirmation = ref('')
const saving = ref(false)
const issue = ref('')

async function save() {
  if (saving.value) return
  if (newPassword.value === currentPassword.value) {
    issue.value = 'Das neue Passwort muss sich vom bisherigen unterscheiden.'
    return
  }
  if (newPassword.value !== confirmation.value) {
    issue.value = 'Die neuen Passwörter stimmen nicht überein.'
    return
  }

  saving.value = true
  issue.value = ''
  try {
    await auth.changePassword(currentPassword.value, newPassword.value)
    currentPassword.value = newPassword.value = confirmation.value = ''
    toast.add({ title: 'Passwort geändert', description: 'Andere Sitzungen wurden beendet.', color: 'success' })
  } catch (error) {
    const status = authErrorStatus(error)
    if (status === 401) return auth.invalidate()
    if (status === 403) {
      currentPassword.value = ''
      issue.value = 'Das aktuelle Passwort ist falsch.'
    } else if (status === 429) issue.value = 'Zu viele Versuche. Bitte warte ein paar Minuten.'
    else issue.value = 'Das Passwort konnte nicht geändert werden. Bitte versuche es erneut.'
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <div class="max-w-4xl">
    <header class="view-heading">
      <h1>Konto &amp; Sicherheit</h1>
    </header>
    <section class="surface mb-5 flex flex-wrap items-center gap-4 p-5 sm:p-6" aria-label="Angemeldetes Konto">
      <span class="grid size-11 shrink-0 place-items-center rounded-full bg-violet-50 text-primary">
        <UIcon name="i-lucide-user-round" class="size-6" />
      </span>
      <div class="min-w-0 flex-1">
        <p class="mb-1 text-xs text-muted">Angemeldet als</p>
        <p class="font-semibold wrap-anywhere">{{ auth.user.value?.email }}</p>
      </div>
      <span class="tag">{{ auth.user.value?.role === 'ADMIN' ? 'Administrator' : 'Benutzer' }}</span>
    </section>

    <NuxtLink :to="pagePaths.portfolios" class="surface mb-5 flex items-center gap-3 p-5 hover:border-primary">
      <UIcon name="i-lucide-wallet" class="text-primary" />
      <span class="flex-1 font-medium">Depots und Anzeigewährung verwalten</span>
      <UIcon name="i-lucide-chevron-right" class="text-muted" />
    </NuxtLink>

    <section class="surface grid items-start gap-6 p-5 sm:p-6 lg:grid-cols-[2fr_3fr] lg:gap-12">
      <div class="surface-heading">
        <div>
          <h2 class="mb-2 flex items-center gap-2">
            <UIcon name="i-lucide-lock-keyhole" class="text-primary" />Passwort ändern
          </h2>
          <p>Du bleibst in diesem Browser angemeldet. Alle anderen Sitzungen werden beendet.</p>
          <p class="mt-2">
            Deine
            <NuxtLink :to="pagePaths.apiKeys" class="font-medium text-primary hover:underline">API-Schlüssel</NuxtLink>
            bleiben gültig.
          </p>
        </div>
      </div>
      <form class="grid min-w-0 gap-4" @submit.prevent="save" @input="issue = ''">
        <input type="hidden" name="username" autocomplete="username" :value="auth.user.value?.email" />
        <UFormField label="Aktuelles Passwort" name="currentPassword">
          <PasswordInput
            label="Aktuelles Passwort"
            v-model="currentPassword"
            autocomplete="current-password"
            maxlength="128"
            required
            :disabled="saving"
            class="w-full"
          />
        </UFormField>
        <UFormField label="Neues Passwort" name="newPassword" hint="12 bis 128 Zeichen">
          <PasswordInput
            label="Neues Passwort"
            v-model="newPassword"
            autocomplete="new-password"
            minlength="12"
            maxlength="128"
            required
            :disabled="saving"
            class="w-full"
          />
        </UFormField>
        <UFormField label="Neues Passwort bestätigen" name="confirmation">
          <PasswordInput
            label="Passwortbestätigung"
            v-model="confirmation"
            autocomplete="new-password"
            minlength="12"
            maxlength="128"
            required
            :disabled="saving"
            class="w-full"
          />
        </UFormField>
        <UAlert v-if="issue" color="error" variant="subtle" :description="issue" role="alert" />
        <UButton type="submit" class="mt-2 justify-self-start" :loading="saving">Passwort ändern</UButton>
      </form>
    </section>
  </div>
</template>
