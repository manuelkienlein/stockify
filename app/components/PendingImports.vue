<script setup lang="ts">
import { catalogClient, catalogError } from '~/utils/catalog'
const { user } = useAuth()
const { apiBase, backendRevision, refreshBackend } = usePortfolio()
const api = catalogClient(apiBase)
const path = computed(() => '/api/v1/portfolios/' + encodeURIComponent(user.value?.portfolioId || '') + '/pending-imports')
const items = ref<{id: string; filename: string}[]>([])
const message = ref('')
const busy = ref(false)
watch([path, backendRevision], async (_, __, onCleanup) => {
  let current = true
  onCleanup(() => { current = false })
  items.value = []
  if (import.meta.server || !user.value) return
  try { const result = await api<typeof items.value>(path.value); if (current) items.value = result }
  catch (e) { if (current) message.value = catalogError(e) }
}, { immediate: true })
async function resume(id: string) {
  busy.value = true
  try {
    const r = await api<{added: number; conflicts: number; duplicates: number}>(path.value + '/' + id + '/resume', { method: 'POST' })
    message.value = r.added + ' gebucht · ' + r.duplicates + ' Duplikate · ' + r.conflicts + ' Konflikte'
    await refreshBackend()
  } catch (e) { message.value = catalogError(e) } finally { busy.value = false }
}
</script>
<template>
  <section v-if="items.length || message" class="surface p-4 grid gap-2">
    <h2>Vorgemerkte Importe</h2><p v-if="message" role="status">{{ message }}</p>
    <div v-for="item in items" :key="item.id" class="flex items-center gap-2">{{ item.filename }}
      <UButton variant="outline" :disabled="busy" @click="resume(item.id)">Import fortsetzen</UButton>
    </div>
  </section>
</template>
