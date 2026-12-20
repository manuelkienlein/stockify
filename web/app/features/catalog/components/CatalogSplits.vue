<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import type { Action } from '~/shared/api/generated/stockify'
import { apiError } from '~/shared/api/http'
import { longDate } from '~/shared/utils/format'
import { pagePaths } from '~/shared/utils/page-paths'

const props = defineProps<{ id: string }>()
const api = catalogClient(useApiBase())
const splits = shallowRef<Action[]>([])
const loading = ref(true)
const issue = ref('')
const today = new Date().toISOString().slice(0, 10)
let request = 0

async function refresh() {
  const current = ++request
  loading.value = true
  issue.value = ''
  try {
    const rows = await api('listCorporateActions', { query: { instrumentId: props.id } })
    // Older Core releases return the entire catalog even when a filter is sent.
    if (current === request) splits.value = rows.filter((row) => row.instrumentId === props.id)
  } catch (e) {
    if (current === request) issue.value = apiError(e)
  } finally {
    if (current === request) loading.value = false
  }
}

onMounted(refresh)
defineExpose({ refresh })
</script>

<template>
  <section class="surface min-w-0 p-5" aria-labelledby="split-title">
    <div class="surface-heading flex-wrap mb-3">
      <h2 id="split-title">
        Splits <span v-if="!loading && !issue" class="tag">{{ splits.length }}</span>
      </h2>
      <UButton
        :to="{ path: pagePaths.marketData, query: { instrumentId: id } }"
        color="neutral"
        variant="link"
        trailing-icon="i-lucide-arrow-up-right"
      >
        Splits verwalten
      </UButton>
    </div>
    <p v-if="loading" role="status" class="text-sm text-muted">Splits werden geladen …</p>
    <p v-else-if="issue" role="alert" class="text-sm text-error">
      {{ issue }} <UButton variant="link" @click="refresh">Erneut laden</UButton>
    </p>
    <p v-else-if="!splits.length" class="text-sm text-muted">
      Für dieses Instrument sind keine Splits im Katalog gespeichert.
    </p>
    <ResponsiveTable v-else label="Splits im Instrumentenkatalog">
      <table class="data-table row-cards">
        <thead>
          <tr>
            <th scope="col">Ex-Tag</th>
            <th scope="col">Art</th>
            <th scope="col">Neue für bisherige Anteile</th>
            <th scope="col">Quelle</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in splits" :key="row.id">
            <td>
              <time :datetime="row.exDate">{{ longDate(row.exDate) }}</time>
              <span v-if="row.exDate > today" class="tag">Geplant</span>
            </td>
            <td data-label="Art">{{ row.newUnits > row.oldUnits ? 'Split' : 'Reverse Split' }}</td>
            <td data-label="Neu für alt">
              <strong>{{ row.newUnits }} für {{ row.oldUnits }}</strong>
            </td>
            <td data-label="Quelle">{{ row.source === 'MANUAL' ? 'Manuell' : row.source }}</td>
          </tr>
        </tbody>
      </table>
    </ResponsiveTable>
  </section>
</template>
