<script setup lang="ts">
import { catalogClient } from '~/features/catalog/api/catalog'
import type { PriceFeed } from '~/shared/api/generated/stockify'
import { apiError } from '~/shared/api/http'
import { longDate } from '~/shared/utils/format'

const props = defineProps<{ id: string }>()
const api = catalogClient(useApiBase())
const feeds = ref<PriceFeed[]>([])
const selected = ref('')
const current = ref('')
const loading = ref(true)
const saving = ref(false)
const issue = ref('')
const saved = ref(false)
let request = 0

async function refresh() {
  const currentRequest = ++request
  loading.value = true
  issue.value = ''
  saved.value = false
  try {
    const rows = await api('listInstrumentPriceFeeds', { path: { id: props.id } })
    if (currentRequest !== request) return
    const pending = selected.value !== current.value
    feeds.value = rows
    current.value = rows.find((row) => row.preferred)?.id ?? ''
    if (!pending || (selected.value && !rows.some((row) => row.id === selected.value))) selected.value = current.value
  } catch (e) {
    if (currentRequest === request) issue.value = apiError(e)
  } finally {
    if (currentRequest === request) loading.value = false
  }
}

async function save() {
  const path = { id: props.id }
  saving.value = true
  saved.value = false
  issue.value = ''
  try {
    if (selected.value) await api('setPreferredPriceFeed', { path, body: { feedId: selected.value } })
    else await api('resetPreferredPriceFeed', { path })
    current.value = selected.value
    saved.value = true
  } catch (e) {
    issue.value = apiError(e)
  } finally {
    saving.value = false
  }
}

onMounted(refresh)
defineExpose({ refresh })
</script>

<template>
  <section class="surface feeds" aria-labelledby="price-feed-title">
    <div class="surface-heading">
      <div>
        <h2 id="price-feed-title">Kursreihen für die Bewertung</h2>
        <p>Die bevorzugte Kursreihe gilt für alle Depots. Die Abrufquelle bleibt unverändert.</p>
      </div>
    </div>
    <p v-if="issue" role="alert">
      {{ issue }}
      <UButton variant="link" :disabled="loading" @click="refresh">Erneut laden</UButton>
    </p>
    <p v-if="loading" role="status">Kursquellen werden geladen …</p>
    <p v-else-if="!feeds.length && !issue">
      Noch keine Kursreihen vorhanden. Importiere Kurse oder trage einen Kurs ein.
    </p>
    <form v-else-if="feeds.length" @submit.prevent="save">
      <fieldset :disabled="saving" @change="saved = false">
        <legend class="sr-only">Bevorzugte Kursreihe</legend>
        <label class="automatic">
          <input v-model="selected" type="radio" name="price-feed" value="" />
          Automatisch auswählen
        </label>
        <ResponsiveTable label="Gespeicherte Kursreihen">
          <table class="data-table row-cards">
            <thead>
              <tr>
                <th scope="col">Bevorzugt</th>
                <th scope="col">Notierung</th>
                <th scope="col">Währung</th>
                <th scope="col">Anbieter</th>
                <th scope="col">Letzter Kurstag</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="feed in feeds" :key="feed.id" :class="{ chosen: selected === feed.id }">
                <td data-label="Bevorzugt">
                  <input
                    v-model="selected"
                    type="radio"
                    name="price-feed"
                    :value="feed.id"
                    :aria-label="
                      [feed.venue, feed.symbol, feed.currency, feed.provider, feed.providerSymbol]
                        .filter(Boolean)
                        .join(' · ')
                    "
                  />
                </td>
                <td data-label="Notierung">
                  {{ [feed.symbol, feed.venue].filter(Boolean).join(' · ') || '–' }}
                  <small v-if="feed.mic && feed.mic !== feed.venue"> · {{ feed.mic }}</small>
                </td>
                <td data-label="Währung">{{ feed.currency }}</td>
                <td data-label="Anbieter">
                  {{ feed.provider === 'MANUAL' ? 'Manuell' : feed.provider }}
                  <span v-if="feed.providerSymbol" class="text-muted"> · {{ feed.providerSymbol }}</span>
                </td>
                <td data-label="Letzter Kurstag">
                  {{ feed.latestQuoteDate ? longDate(feed.latestQuoteDate) : 'Noch kein Kurs' }}
                </td>
              </tr>
            </tbody>
          </table>
        </ResponsiveTable>
      </fieldset>
      <p>Es zählt der jüngste Kurstag. Bei gleichem Datum haben manuelle Kurse Vorrang.</p>
      <div v-if="selected !== current || saved" class="flex flex-wrap items-center gap-3">
        <UButton v-if="selected !== current" type="submit" :loading="saving">Kurswahl speichern</UButton>
        <span v-if="saved" role="status">Kurswahl gespeichert.</span>
      </div>
    </form>
  </section>
</template>

<style scoped>
.feeds,
form {
  display: grid;
  gap: 0.85rem;
  grid-template-columns: minmax(0, 1fr);
  font-size: 0.875rem;
}
.feeds {
  padding: 1.25rem;
}
fieldset {
  min-width: 0;
}
.automatic {
  display: inline-flex;
  align-items: center;
  gap: 0.6rem;
  margin-bottom: 0.75rem;
  cursor: pointer;
}
input {
  width: 1rem;
  height: 1rem;
  accent-color: var(--primary);
  cursor: pointer;
}
td:first-child {
  text-align: center;
}
td {
  white-space: nowrap;
}
.data-table tbody tr.chosen {
  background: color-mix(in srgb, var(--primary) 6%, white);
}
form > p {
  color: var(--muted);
}
</style>
