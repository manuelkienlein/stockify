<script setup lang="ts">
import { catalogClient, type CatalogProfile, type Valuation } from '~/features/catalog/api/catalog'
import { apiError } from '~/shared/api/http'
import { longDate, numberFormat } from '~/shared/utils/format'
const props = defineProps<{ id: string }>()
const apiBase = useApiBase()
const api = catalogClient(apiBase)
const profile = ref<CatalogProfile>()
const valuations = ref<Valuation[]>([])
const issue = ref('')
onMounted(async () => {
  const path = '/api/v1/catalog/instruments/' + encodeURIComponent(props.id)
  try {
    const [p, history] = await Promise.all([api<CatalogProfile>(path), api<Valuation[]>(path + '/valuations')])
    profile.value = p
    valuations.value = history
  } catch (e) {
    issue.value = apiError(e)
  }
})
const fields = computed(() => {
  const p = profile.value
  return p
    ? [
        ['Emittent', p.issuer],
        ['Branche', p.industry],
        ['Sitzland', p.issuerCountry],
        ['Unternehmen', p.companyDescription],
        ['Abgebildeter Index', p.benchmark],
        ['Laufende Kosten', p.expenseRatio == null ? null : numberFormat(Number(p.expenseRatio), 3) + ' % p. a.'],
        [
          'Ertragsverwendung',
          p.distribution === 'ACCUMULATING' ? 'Thesaurierend' : p.distribution === 'DISTRIBUTING' ? 'Ausschüttend' : '',
        ],
        ['Replikation', p.replication],
      ].filter((field): field is [string, string] => !!field[1])
    : []
})
</script>
<template>
  <div>
    <p v-if="issue" role="alert">{{ issue }}</p>
    <dl v-if="fields.length" class="my-3 grid gap-2">
      <div v-for="[label, value] in fields" :key="label">
        <dt class="text-muted">{{ label }}</dt>
        <dd>{{ value }}</dd>
      </div>
    </dl>
    <details v-if="valuations.length" class="my-3">
      <summary>
        KGV-Verlauf · {{ numberFormat(Number(valuations[0]!.peTtm), 2) }} am {{ longDate(valuations[0]!.date) }}
      </summary>
      <table class="data-table">
        <thead>
          <tr>
            <th>Stichtag</th>
            <th>KGV (TTM)</th>
            <th>Quelle</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="row in valuations" :key="row.date + row.source">
            <td>{{ longDate(row.date) }}</td>
            <td>{{ numberFormat(Number(row.peTtm), 2) }}</td>
            <td>{{ row.source }}</td>
          </tr>
        </tbody>
      </table>
    </details>
  </div>
</template>
