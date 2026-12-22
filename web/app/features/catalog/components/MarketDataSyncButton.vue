<script setup lang="ts">
const props = defineProps<{
  name: string
  active: boolean
  disabled?: boolean
  unavailable?: string
  direct?: boolean
  local?: boolean
  paused?: boolean
}>()
defineEmits<{ toggle: [] }>()

const description = computed(() => {
  if (props.unavailable) return props.unavailable
  if (props.direct) return props.active ? 'Automatischen EODHD-Abruf stoppen' : 'Kurse regelmäßig über EODHD abrufen'
  if (props.active) return 'Market-Data-Abgleich stoppen und lokale Daten behalten'
  return props.local
    ? 'Jetzt und regelmäßig über Market Data abrufen'
    : 'Lokal hinzufügen und regelmäßig synchronisieren'
})
const hint = computed(() =>
  props.paused && !props.unavailable ? description.value + ' (Zeitplan deaktiviert)' : description.value,
)
</script>

<template>
  <UTooltip :text="hint">
    <span class="inline-flex">
      <UButton
        type="button"
        size="sm"
        :icon="unavailable ? 'i-lucide-cloud-off' : active ? 'i-lucide-cloud-check' : 'i-lucide-cloud-download'"
        :variant="active ? 'soft' : 'ghost'"
        :color="active ? 'primary' : 'neutral'"
        :aria-pressed="active"
        :aria-label="name + ' · ' + hint"
        :disabled="disabled || !!unavailable"
        @click="$emit('toggle')"
      />
    </span>
  </UTooltip>
</template>
