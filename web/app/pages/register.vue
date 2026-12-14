<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { authErrorStatus } from '~/features/auth/composables/useAuth'
import { authReturnPath } from '~/features/auth/utils/auth-navigation'

definePageMeta({ layout: 'auth' })
useSeoMeta({ title: 'Konto erstellen | Stockify' })

const route = useRoute()
const auth = useAuth()
const email = ref('')
const password = ref('')
const issue = ref('')
const submitting = ref(false)
const redirect = computed(() => authReturnPath(route.query.redirect))

async function submit() {
  if (submitting.value) return
  issue.value = ''
  submitting.value = true
  try {
    await auth.register(email.value, password.value)
    password.value = ''
    await navigateTo(redirect.value, { replace: true })
  } catch (error) {
    const status = authErrorStatus(error)
    issue.value =
      status === 409
        ? 'Die E-Mail-Adresse ist bereits registriert.'
        : status === 429
          ? 'Zu viele Versuche. Versuche es in ein paar Minuten erneut.'
          : status === 400
            ? 'Prüfe E-Mail-Adresse und Passwort.'
            : 'Konto konnte nicht erstellt werden. Versuche es erneut. Wenn das Problem bleibt, wende dich an die Verwaltung deiner Stockify-Instanz.'
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div>
    <h1 class="text-xl font-bold mb-4">Konto erstellen</h1>
    <form class="grid gap-4" @submit.prevent="submit">
      <UFormField label="E-Mail-Adresse" name="email" required>
        <UInput v-model="email" type="email" autocomplete="username" maxlength="254" required class="w-full" />
      </UFormField>
      <UFormField label="Passwort" name="password" hint="Mindestens 12 Zeichen" required>
        <PasswordInput
          label="Passwort"
          v-model="password"
          autocomplete="new-password"
          minlength="12"
          maxlength="128"
          required
          class="w-full"
        />
      </UFormField>
      <UAlert v-if="issue" color="error" variant="subtle" :description="issue" role="alert" />
      <UButton type="submit" :loading="submitting" block>Konto erstellen</UButton>
    </form>
    <p class="mt-5 text-sm text-muted">
      <NuxtLink :to="{ path: pagePaths.login, query: { redirect } }" class="font-semibold text-primary hover:underline"
        >Zur Anmeldung</NuxtLink
      >
    </p>
  </div>
</template>
