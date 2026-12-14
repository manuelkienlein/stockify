<script setup lang="ts">
import { percent, tone } from '~/shared/utils/format'

defineProps<{
  label: string
  value: string
  icon: string
  tint: 'violet' | 'blue' | 'green'
  to?: string
  change?: number
}>()
const NuxtLink = resolveComponent('NuxtLink')
</script>

<template>
  <component
    :is="to ? NuxtLink : 'article'"
    :to="to"
    class="surface research-stat"
    :class="{ 'research-stat-link': to }"
  >
    <span class="stat-icon" :data-tint="tint"><UIcon :name="icon" /></span>
    <div>
      <span>{{ label }}</span>
      <strong
        >{{ value }}
        <small v-if="change !== undefined" :class="tone(change)">{{ percent(change, 2, true) }}</small></strong
      >
    </div>
    <UIcon v-if="to" class="stat-chevron" name="i-lucide-chevron-right" />
  </component>
</template>

<style scoped>
.research-stat {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding: 17px;
}
.research-stat > div {
  display: grid;
  gap: 3px;
  min-width: 0;
}
.research-stat > div > span {
  color: var(--muted);
  font-size: 0.79rem;
  font-weight: 600;
}
.research-stat strong {
  color: var(--ink);
  font-size: 1.15rem;
  line-height: 1.2;
  letter-spacing: -0.025em;
}
.research-stat small {
  margin-left: 4px;
  font-size: 0.8rem;
  font-weight: 700;
}
.stat-icon {
  display: grid;
  place-items: center;
  width: 37px;
  height: 37px;
  border-radius: 9px;
  flex: 0 0 37px;
  font-size: 18px;
}
.stat-icon[data-tint='violet'] {
  background: #ede8ff;
  color: #6548ec;
}
.stat-icon[data-tint='blue'] {
  background: #e6effc;
  color: #3668b6;
}
.stat-icon[data-tint='green'] {
  background: #dff4e9;
  color: #087f60;
}
.stat-chevron {
  margin-left: auto;
  color: var(--muted);
  flex-shrink: 0;
}
.research-stat-link:hover {
  border-color: #bfb3ff;
}
@media (max-width: 730px) {
  .research-stat {
    padding: 12px;
  }
  .research-stat-link {
    grid-column: 1 / -1;
  }
}
</style>
