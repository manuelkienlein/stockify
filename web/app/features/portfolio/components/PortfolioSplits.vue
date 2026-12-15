<script setup lang="ts">
import { apiError, createApiClient } from '~/shared/api/http'
import { longDate } from '~/shared/utils/format'
import type { Split } from '~/shared/api/generated/stockify'

const { user } = useAuth()
const { apiBase, assets, backendRevision } = usePortfolio()
const api = createApiClient(apiBase)
const portfolio = computed(() => user.value?.portfolioId)
const splits = ref<Split[]>([])
const error = ref('')
const names = computed(() => new Map(assets.value.map((asset) => [asset.id, asset.name])))

async function load() {
  const portfolioId = portfolio.value
  splits.value = []
  error.value = ''
  if (!portfolioId) return
  try {
    const rows = await api('listPortfolioSplits', { path: { portfolioId } })
    if (portfolio.value === portfolioId)
      splits.value = rows.filter((row) => row.state !== 'BOOKED' && row.state !== 'APPLIED')
  } catch (e) {
    if (portfolio.value === portfolioId) error.value = apiError(e)
  }
}
watch([portfolio, backendRevision], load)
onMounted(load)
</script>

<template>
  <section v-if="splits.length || error" class="surface split-panel">
    <h2>Kapitalmaßnahmen</h2>
    <UAlert v-if="error" :description="error" color="error" variant="subtle" />
    <article v-for="row in splits" :key="row.actionId">
      <div>
        <strong
          >{{ names.get(row.instrumentId) ?? row.instrumentId }} · {{ row.newUnits }} für {{ row.oldUnits }}</strong
        >
        <p>Ex-Tag {{ longDate(row.exDate) }} · {{ row.source }}</p>
        <p v-if="row.state === 'REVIEW'">
          Bestand oder Bruchstücke prüfen. Bitte die tatsächliche Stückzahländerung vom Broker importieren.
        </p>
        <p v-else>{{ row.beforeUnits }} → {{ row.afterUnits }} Stück zu Tagesbeginn</p>
      </div>
      <UBadge color="neutral" variant="subtle">{{
        row.state === 'UPCOMING'
          ? 'Angekündigt'
          : row.state === 'REVIEW'
            ? 'Prüfung erforderlich'
            : 'Automatisch berücksichtigt'
      }}</UBadge>
    </article>
  </section>
</template>

<style scoped>
.split-panel {
  display: grid;
  gap: 0.75rem;
  padding: 1.15rem;
}
h2 {
  font-size: 1rem;
  font-weight: 650;
}
article {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 0.75rem;
  font-size: 0.9rem;
}
p {
  color: var(--muted);
  font-variant-numeric: tabular-nums;
}
</style>
