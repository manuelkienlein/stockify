<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { companyMetrics } from '~/features/research/utils/company-metrics'
import type { FinancialPeriod } from '~/features/research/api/research-backend'
import type { Revision } from '~/shared/api/generated/stockify'

const props = defineProps<{ id: string; period: FinancialPeriod }>()
const apiBase = useApiBase()
const api = catalogClient(apiBase)

const origins: Record<string, string> = {
  MANUAL: 'Manuell',
  PROVIDER: 'Anbieter',
  ZIP: 'Katalogimport',
  LEGACY: 'Altbestand',
  CORRECTION: 'Korrektur',
}
const labels = new Map(companyMetrics.map((m) => [m.key.replace(/[A-Z]/g, (c) => '_' + c.toLowerCase()), m.label]))
const revisions = ref<Revision[]>()
const error = ref('')
const loading = ref(false)

async function load() {
  if (revisions.value || loading.value) return
  const row = props.period
  loading.value = true
  error.value = ''
  try {
    revisions.value = await api<Revision[]>(
      '/api/v1/instruments/' + encodeURIComponent(props.id) + '/fundamentals/history',
      {
        query: { year: row.fiscalYear, period: row.fiscalPeriod, currency: row.currency, source: row.source },
      },
    )
  } catch (e) {
    error.value = apiError(e)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <details @toggle="($event.target as HTMLDetailsElement).open && load()">
    <summary>Änderungsverlauf und Quellen</summary>
    <p v-if="loading" role="status">Verlauf wird geladen …</p>
    <p v-if="error" role="alert">
      {{ error }} <UButton type="button" variant="link" @click="load">Erneut laden</UButton>
    </p>
    <details v-for="item in revisions" :key="item.id">
      <summary>
        {{ item.scope === 'COMPANY' ? 'Unternehmen' : 'Aktie' }} · Version {{ item.version }} ·
        {{ origins[item.origin] }} · {{ new Date(item.recordedAt).toLocaleString('de-DE') }}
      </summary>
      <p v-if="item.periodStart">Zeitraum {{ item.periodStart }} bis {{ period.periodEnd }}</p>
      <p v-if="item.publishedOn">Veröffentlicht am {{ item.publishedOn }}</p>
      <p v-if="item.documents">SEC-Belege {{ item.documents }}</p>
      <p v-if="item.origin === 'CORRECTION'">Nur die aufgeführten Felder überschreiben den Anbieterstand.</p>
      <dl>
        <template v-for="(value, key) in item.values" :key="key">
          <dt>{{ labels.get(String(key)) ?? key }}</dt>
          <dd>{{ value.replace('.', ',') }}</dd>
        </template>
      </dl>
    </details>
  </details>
</template>

<style scoped>
details {
  margin-block: 1rem;
  overflow-wrap: anywhere;
}
summary {
  cursor: pointer;
  font-weight: 600;
}
details details {
  padding-inline-start: 0.8rem;
  font-size: 0.9rem;
}
dl {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0.3rem;
  margin-block: 0.7rem;
}
dd {
  font-variant-numeric: tabular-nums;
}
</style>
