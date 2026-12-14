<script setup lang="ts">
import { pagePaths } from '~/shared/utils/page-paths'
import { longDate, numberFormat, percent, tone } from '~/shared/utils/format'
import type { Asset } from '~/shared/domain/portfolio-data'

const props = defineProps<{
  items: Asset[]
  saved: string[]
}>()

const emit = defineEmits<{ toggle: [assetId: string] }>()

type SortKey = 'name' | 'price' | 'dailyChangePct' | 'pe'
const sortKey = defineModel<SortKey>('sortKey', { default: 'name' })
const direction = defineModel<'ascending' | 'descending'>('direction', { default: 'ascending' })
const showChange = computed(() => props.items.some((item) => item.dailyChangePct != null))
const sorting = [
  { key: 'name', label: 'Wertpapier' },
  { key: 'price', label: 'Kurs' },
  { key: 'dailyChangePct', label: 'Zum Vorkurs' },
  { key: 'pe', label: 'KGV' },
] as const

const columns = computed(() => sorting.filter((c) => c.key !== 'dailyChangePct' || showChange.value))
function setSorting(key: SortKey) {
  if (sortKey.value === key) {
    direction.value = direction.value === 'ascending' ? 'descending' : 'ascending'
    return
  }
  sortKey.value = key
  direction.value = key === 'name' ? 'ascending' : 'descending'
}

const sorted = computed(() => {
  const key = sortKey.value
  const factor = direction.value === 'ascending' ? 1 : -1

  return [...props.items].sort((a, b) => {
    if (key === 'name') return factor * a.name.localeCompare(b.name, 'de')
    const first = a[key]
    const second = b[key]
    if (first == null) return second == null ? 0 : 1
    if (second == null) return -1
    return factor * (first - second)
  })
})

const savedIds = computed(() => new Set(props.saved))
</script>

<template>
  <div class="research-table-wrap">
    <table class="data-table research-table">
      <thead>
        <tr>
          <th
            v-for="column in columns"
            :key="column.key"
            :class="['header-cell', `col-${column.key}`]"
            :aria-sort="sortKey === column.key ? direction : undefined"
            scope="col"
          >
            <button
              type="button"
              class="sort-label"
              :title="
                column.key === 'dailyChangePct'
                  ? 'Änderung zum vorherigen verfügbaren Schlusskurs in gleicher Währung'
                  : undefined
              "
              @click="setSorting(column.key)"
            >
              {{ column.label }}
              <UIcon
                :name="
                  sortKey === column.key
                    ? direction === 'ascending'
                      ? 'i-lucide-arrow-up'
                      : 'i-lucide-arrow-down'
                    : 'i-lucide-chevrons-up-down'
                "
                aria-hidden="true"
                :class="{ 'sort-active': sortKey === column.key }"
              />
            </button>
          </th>
          <th scope="col" class="col-favorite"><span class="sr-only">Watchlist</span></th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="asset in sorted" :key="asset.id">
          <td class="col-name">
            <NuxtLink :to="pagePaths.researchInstrument(asset.id)" class="asset-link">
              <span class="asset-mark" :style="{ '--asset-color': asset.color }">{{ asset.initials }}</span>
              <span class="asset-name">
                <strong>{{ asset.name }}</strong>
                <span
                  >{{ asset.symbol }} <span class="asset-category">· {{ asset.category }}</span></span
                >
              </span>
            </NuxtLink>
          </td>
          <td class="col-price">
            {{
              asset.price > 0 && asset.priceCurrency
                ? numberFormat(asset.price, asset.price < 0.01 ? 6 : 2) + ' ' + asset.priceCurrency
                : '–'
            }}
            <small v-if="asset.priceDate" class="asset-name">{{ longDate(asset.priceDate) }}</small>
          </td>
          <td v-if="showChange" class="col-dailyChangePct">
            <span class="change-value" :class="tone(asset.dailyChangePct)">{{
              percent(asset.dailyChangePct, 2, true)
            }}</span>
          </td>
          <td class="col-pe">{{ asset.pe == null ? '–' : numberFormat(asset.pe, 1) }}</td>
          <td class="col-favorite">
            <UButton
              type="button"
              color="neutral"
              variant="ghost"
              icon="i-lucide-star"
              :class="{ 'is-tracked': savedIds.has(asset.id) }"
              :aria-pressed="savedIds.has(asset.id)"
              :aria-label="
                savedIds.has(asset.id)
                  ? `${asset.name} aus der Watchlist entfernen`
                  : `${asset.name} zur Watchlist hinzufügen`
              "
              @click="emit('toggle', asset.id)"
            />
          </td>
        </tr>
      </tbody>
    </table>
  </div>
</template>

<style scoped>
.research-table-wrap {
  width: 100%;
  overflow-x: auto;
}
.research-table {
  width: 100%;
  min-width: 440px;
  border-collapse: collapse;
}
.research-table th,
.research-table td {
  text-align: right;
  white-space: nowrap;
  padding: 11px 18px;
}
.research-table th {
  background: #f7f8fb;
}
.research-table td {
  font-variant-numeric: tabular-nums;
  font-size: 0.88rem;
  font-weight: 560;
}
.research-table tr + tr td {
  border-top: 1px solid var(--line);
}
.research-table tbody tr:hover {
  background: #fafaff;
}
.research-table .col-name {
  width: 100%;
  text-align: left;
}
.research-table .col-favorite {
  width: 42px;
  padding-left: 0;
}
.header-cell {
  color: var(--muted);
  font-size: 0.77rem;
}
.sort-label {
  display: inline-flex;
  gap: 5px;
  align-items: center;
  font-weight: 650;
  color: inherit;
}
.sort-label:hover,
.sort-active {
  color: var(--primary);
}
.sort-label > span {
  width: 13px;
  height: 13px;
}
.asset-link {
  display: inline-flex;
  align-items: center;
  gap: 11px;
}
.asset-mark {
  display: inline-grid;
  place-items: center;
  flex: 0 0 35px;
  width: 35px;
  height: 35px;
  border-radius: 8px;
  background: color-mix(in srgb, var(--asset-color), white 88%);
  color: color-mix(in srgb, var(--asset-color), #1b2038 28%);
  font-size: 0.72rem;
  font-weight: 750;
}
.asset-name {
  display: grid;
  text-align: left;
  color: var(--muted);
  line-height: 1.4;
  font-size: 0.75rem;
}
.asset-name strong {
  color: var(--ink);
  font-size: 0.885rem;
  font-weight: 680;
}
.asset-link:hover strong {
  color: var(--primary);
}
.change-value {
  font-weight: 680;
}
.is-tracked {
  color: #b27615;
}
.is-tracked :deep(svg) {
  fill: #f9d26c;
}
@media (max-width: 760px) {
  .research-table th,
  .research-table td {
    padding-inline: 12px;
  }
  .research-table .col-pe,
  .asset-category {
    display: none;
  }
}
@media (max-width: 520px) {
  .research-table {
    min-width: 0;
    table-layout: fixed;
  }
  .research-table .col-price,
  .research-table .col-dailyChangePct {
    width: 72px;
  }
  .research-table .col-favorite {
    width: 39px;
  }
  .research-table th,
  .research-table td {
    padding-inline: 7px;
  }
  .asset-link {
    display: flex;
    gap: 6px;
    min-width: 0;
  }
  .asset-name {
    min-width: 0;
  }
  .asset-name strong {
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
    font-size: 0.82rem;
  }
  .asset-mark {
    width: 26px;
    height: 26px;
    flex-basis: 26px;
    border-radius: 6px;
  }
}
</style>
