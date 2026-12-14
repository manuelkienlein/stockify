<script setup lang="ts">
defineProps<{ label: string }>()
const password = defineModel<string>({ required: true })
const visible = ref(false)
watch(password, (value) => {
  if (!value) visible.value = false
})
</script>
<template>
  <UInput v-model="password" :type="visible ? 'text' : 'password'" class="w-full">
    <template #trailing>
      <UButton
        type="button"
        color="neutral"
        variant="ghost"
        size="sm"
        :aria-label="label + (visible ? ' verbergen' : ' anzeigen')"
        :title="visible ? 'Verbergen' : 'Anzeigen'"
        :icon="visible ? 'i-lucide-eye-off' : 'i-lucide-eye'"
        @click="visible = !visible"
      />
    </template>
  </UInput>
</template>
