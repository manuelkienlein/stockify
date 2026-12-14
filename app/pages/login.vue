<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { authErrorStatus } from '~/features/auth/composables/useAuth'
import { authReturnPath } from '~/features/auth/utils/auth-navigation'

definePageMeta({ layout: 'auth' })
useSeoMeta({ title: 'Anmelden | Stockify' })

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
    await auth.logIn(email.value, password.value)
    password.value = ''
    await navigateTo(redirect.value, { replace: true })
  } catch (error) {
    const status = authErrorStatus(error)
    issue.value =
      status === 401 || status === 400
        ? 'E-Mail-Adresse oder Passwort ist ungültig.'
        : status === 429
          ? 'Zu viele Anmeldeversuche. Versuche es in ein paar Minuten erneut.'
          : 'Anmeldung fehlgeschlagen. Versuche es erneut. Wenn das Problem bleibt, wende dich an die Verwaltung deiner Stockify-Instanz.'
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div>
    <h1 class="text-xl font-bold mb-4">Anmelden</h1>
    <form class="grid gap-4" @submit.prevent="submit">
      <UFormField label="E-Mail-Adresse" name="email" required>
        <UInput
          v-model="email"
          type="email"
          autocomplete="username"
          maxlength="254"
          autofocus
          required
          class="w-full"
        />
      </UFormField>
      <UFormField label="Passwort" name="password" required>
        <PasswordInput
          label="Passwort"
          v-model="password"
          autocomplete="current-password"
          maxlength="128"
          required
          class="w-full"
        />
      </UFormField>
      <UAlert v-if="issue" color="error" variant="subtle" :description="issue" role="alert" />
      <UButton type="submit" :loading="submitting" block>Anmelden</UButton>
    </form>
    <details class="mt-4 text-sm text-muted">
      <summary class="cursor-pointer">Passwort vergessen?</summary>
      <p class="mt-2">
        Wende dich an die Person, die deine Stockify-Instanz verwaltet. Teile ihr nur deine E-Mail-Adresse mit.
      </p>
    </details>
    <p class="mt-5 text-sm text-muted">
      <NuxtLink
        :to="{ path: pagePaths.register, query: { redirect } }"
        class="font-semibold text-primary hover:underline"
        >Konto erstellen</NuxtLink
      >
    </p>
  </div>
</template>
