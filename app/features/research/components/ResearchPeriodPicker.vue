<script setup lang="ts">
import { periods, type Period } from '~/features/research/utils/research'

const period = defineModel<Period>({ required: true })
</script>

<template>
  <div class="choice-bar research-periods" role="group" aria-label="Zeitraum">
    <button
      v-for="entry in periods"
      :key="entry.value"
      type="button"
      :aria-pressed="period === entry.value"
      :class="{ 'is-active': period === entry.value }"
      @click="period = entry.value"
    >
      {{ entry.label }}
    </button>
  </div>
</template>

<style scoped>
.research-periods {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 2px;
  padding: 3px;
  border: 1px solid var(--line);
  border-radius: 9px;
  background: #f7f8fb;
}

.research-periods button {
  padding: 5px 9px;
  border-radius: 6px;
  color: var(--muted);
  font-size: 0.79rem;
  font-weight: 650;
  white-space: nowrap;
}

.research-periods button:hover {
  color: var(--ink);
}
.research-periods .is-active {
  color: var(--primary);
  background: white;
  box-shadow: 0 1px 3px #15213a18;
}
</style>
