<script setup lang="ts">
import { apiError } from '~/shared/api/http'
import { changedFields } from '~/features/transactions/utils/import-conflicts'
import { numberFormat } from '~/shared/utils/format'
import { parseTransactionCsv, type CsvPreview } from '~/features/transactions/utils/transaction-csv'

const { baseCurrency } = usePortfolioCurrency()
defineProps<{ destination: string }>()
const open = defineModel<boolean>('open', { required: true })
const { user } = useAuth()
const { loadCatalog } = useInstrumentCatalog()
const { archiveUpload, previewImport, importTransactions, importStatus, refreshBackend } = usePortfolio()
const toast = useToast()
const filename = ref('')
const uploadId = ref('')
const needsCheck = ref(false)
const original = shallowRef<File>()
const preview = ref<CsvPreview>()
const issue = ref('')
const loading = ref(false)
const saving = ref(false)
const dropActive = ref(false)
const fileInput = ref<HTMLInputElement>()
const plan = ref<Awaited<ReturnType<typeof previewImport>>>()
const newRows = computed(() => plan.value?.added ?? 0)
const pendingRows = computed(() => plan.value?.pending ?? 0)
const brokerFile = computed(() => preview.value?.format === 'trade-republic')
let fileRead = 0

// A closed dialog can be reopened to resolve an interrupted import on this page.
watch(open, () => {
  if (!uploadId.value) reset()
})

function reset() {
  fileRead += 1
  needsCheck.value = false
  filename.value = uploadId.value = ''
  original.value = undefined
  preview.value = undefined
  plan.value = undefined
  issue.value = ''
  dropActive.value = false
  loading.value = false
  if (fileInput.value) fileInput.value.value = ''
}

async function load(file?: File) {
  if (!file || saving.value || needsCheck.value) return
  reset()
  const request = fileRead
  filename.value = file.name
  if (file.size > 10 * 1024 * 1024) {
    issue.value = 'Die Datei darf maximal 10 MiB groß sein.'
    return
  }
  if (!/\.(csv|tsv|txt)$/i.test(file.name)) {
    issue.value = 'Wähle eine CSV-, TSV- oder Textdatei.'
    return
  }

  loading.value = true
  try {
    const [bytes, assets] = await Promise.all([file.arrayBuffer(), loadCatalog()])
    if (request !== fileRead) return
    let raw: string
    try {
      raw = new TextDecoder('utf-8', { fatal: true }).decode(bytes)
    } catch {
      throw new Error('Die Datei ist nicht in UTF-8 kodiert. Bitte erneut als UTF-8 exportieren.')
    }
    const parsed = parseTransactionCsv(raw, assets, baseCurrency.value)
    const checked = await previewImport(parsed, file.name)
    if (request !== fileRead) return
    original.value = file
    preview.value = parsed
    plan.value = checked
  } catch (error) {
    if (request === fileRead)
      issue.value = error instanceof Error && !('response' in error) ? error.message : apiError(error)
  } finally {
    if (request === fileRead) loading.value = false
  }
}

function onFileChange(event: Event) {
  const input = event.target as HTMLInputElement
  void load(input.files?.[0])
}

function onDrop(event: DragEvent) {
  dropActive.value = false
  void load(event.dataTransfer?.files[0])
}

async function checkStatus() {
  const file = preview.value
  if (!file || !uploadId.value || saving.value) return
  saving.value = true
  issue.value = ''
  try {
    const batch = await importStatus(uploadId.value)
    if (batch.status === 'UPLOADED') {
      plan.value = await previewImport(file, filename.value)
      needsCheck.value = false
      return
    }
    if (batch.status !== 'COMPLETED' && batch.status !== 'PENDING') {
      issue.value = 'Der Buchungsstand ist noch unbekannt. Bitte später erneut prüfen.'
      return
    }
    toast.add({
      title: batch.status === 'PENDING' ? 'Import vorgemerkt' : 'Import abgeschlossen',
      description: `${batch.added} gebucht · ${batch.duplicates} Duplikate · ${batch.conflicts} Konflikte`,
      color: 'success',
    })
    reset()
    open.value = false
    await refreshBackend()
  } catch (error) {
    issue.value = apiError(error)
  } finally {
    saving.value = false
  }
}

async function commit() {
  const file = preview.value
  if (needsCheck.value || !file || !original.value || (!newRows.value && !pendingRows.value) || saving.value) return
  issue.value = ''
  saving.value = true
  try {
    const portfolioId = user.value?.portfolioId
    if (!uploadId.value) uploadId.value = (await archiveUpload(original.value)).id
    if (user.value?.portfolioId !== portfolioId) return
    const { added, duplicates, conflicts, pending } = await importTransactions(file, filename.value, uploadId.value)
    const details = [
      duplicates ? `${duplicates} bereits erfasste Buchungen übersprungen.` : '',
      conflicts ? `${conflicts} widersprüchliche Buchungen ausgelassen.` : '',
      file.issues.length ? `${file.issues.length} nicht importierbare Zeilen ausgelassen.` : '',
    ].filter(Boolean)
    toast.add({
      title: pending
        ? added + ' gebucht · ' + pending + ' vorgemerkt'
        : added
          ? `${added} ${added === 1 ? 'Buchung importiert' : 'Buchungen importiert'}`
          : 'Keine neuen Buchungen',
      description: details.join(' ') || undefined,
      color: added ? 'success' : 'warning',
      icon: added ? 'i-lucide-circle-check' : 'i-lucide-info',
    })
    reset()
    open.value = false
  } catch (error) {
    needsCheck.value = !!uploadId.value
    issue.value = uploadId.value
      ? apiError(error)
      : 'Archivierung nicht bestätigt. Keine Buchungen übermittelt. ' + apiError(error)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <UModal
    v-model:open="open"
    :title="`CSV importieren · ${destination}`"
    description="Wähle einen Trade-Republic-Export oder eine Stockify-CSV und prüfe die Buchungen vor dem Import."
    :dismissible="!saving"
    :close="!saving"
    :ui="{ content: 'sm:max-w-2xl' }"
  >
    <template #body>
      <div class="import-content">
        <input
          ref="fileInput"
          class="sr-only"
          tabindex="-1"
          type="file"
          accept=".csv,.tsv,.txt,text/csv,text/tab-separated-values"
          aria-label="CSV-Datei auswählen"
          @change="onFileChange"
        />
        <button
          v-if="!preview"
          type="button"
          class="import-drop"
          :class="{ 'drop-active': dropActive }"
          :disabled="loading"
          @click="fileInput?.click()"
          @dragover.prevent="dropActive = true"
          @dragleave.prevent="dropActive = false"
          @drop.prevent="onDrop"
        >
          <span class="import-drop-icon"
            ><UIcon :name="loading ? 'i-lucide-loader-circle' : 'i-lucide-upload'" :class="{ 'animate-spin': loading }"
          /></span>
          <strong>{{ loading ? 'Datei wird gelesen …' : 'Datei auswählen oder hier ablegen' }}</strong>
          <span>CSV oder TSV · bis 10 MiB · Speichern erst nach Bestätigung</span>
        </button>

        <UAlert
          v-if="uploadId"
          :color="needsCheck ? 'warning' : 'info'"
          variant="subtle"
          title="Originaldatei gespeichert"
          role="status"
          :description="
            needsCheck
              ? 'Buchungsstand unklar. Prüfe den Status, bevor du den Import erneut startest.'
              : saving
                ? 'Buchungen werden übermittelt …'
                : 'Noch keine Buchung bestätigt. Die Vorschau wurde aktualisiert. Beim Fortsetzen wird das gespeicherte Original verwendet.'
          "
        />
        <UAlert
          v-if="issue"
          color="error"
          variant="subtle"
          icon="i-lucide-circle-alert"
          :description="issue"
          role="alert"
        />

        <div v-if="preview && plan" class="import-preview">
          <div class="import-file">
            <div class="import-file-name">
              <span class="import-drop-icon"><UIcon name="i-lucide-file-spreadsheet" /></span>
              <div>
                <strong>{{ filename }}</strong>
                <p>
                  {{ brokerFile ? 'Trade-Republic-Export' : 'Stockify-CSV' }} ·
                  {{ numberFormat(preview.sourceRows, 0) }} Dateizeilen
                </p>
              </div>
            </div>
            <UButton
              v-if="!needsCheck"
              color="neutral"
              variant="ghost"
              label="Andere Datei"
              :disabled="saving"
              @click="reset()"
            />
          </div>
          <div class="import-summary" aria-label="Importübersicht" aria-live="polite">
            <div class="import-stat stat-new">
              <strong>{{ numberFormat(newRows, 0) }}</strong
              ><span>Neu</span>
            </div>
            <div class="import-stat">
              <strong>{{ numberFormat(plan.duplicates, 0) }}</strong
              ><span>Bereits erfasst</span>
            </div>
            <div class="import-stat">
              <strong>{{ numberFormat(plan.conflicts, 0) }}</strong
              ><span>Konflikte</span>
            </div>
            <div class="import-stat">
              <strong>{{ numberFormat(preview.issues.length, 0) }}</strong
              ><span>Übersprungene Zeilen</span>
            </div>
          </div>
          <div class="import-destination">
            <UIcon name="i-lucide-wallet" />
            <div>
              <strong class="wrap-anywhere">{{ destination }}</strong>
              <p v-if="brokerFile">
                Kurse und Bruttobeträge stammen aus dem Export. Nettobeträge berücksichtigen Handelsgebühren. Steuern
                erscheinen als eigene Buchungen.
              </p>
            </div>
          </div>
          <p v-if="pendingRows" role="status">
            {{ pendingRows }} {{ pendingRows === 1 ? 'Buchung wird' : 'Buchungen werden' }} vorgemerkt. Zugehörige
            Steuerbuchungen bleiben beim Vorgang. Sobald die ISIN im Katalog vorhanden ist, ordnet Stockify das
            Wertpapier automatisch zu. Unter „Vorgemerkte Importe“ kannst du zugeordnete Vorgänge buchen, auch wenn
            andere noch offen sind.
          </p>
          <p v-else-if="!newRows && plan.duplicates && !plan.conflicts && !preview.issues.length" class="import-status">
            <UIcon name="i-lucide-circle-check" /> Alle Buchungen aus dieser Datei sind bereits erfasst.
          </p>
          <p v-else-if="!newRows" class="import-status">
            <UIcon name="i-lucide-info" /> Diese Datei enthält keine neuen Buchungen, die übernommen werden können.
          </p>

          <div v-if="plan.conflicts" class="import-issues" role="status">
            <strong><UIcon name="i-lucide-triangle-alert" /> Abweichende Buchungen</strong>
            <p>
              Diese Buchungen und zugehörige Steuerzeilen werden ausgelassen. Vergleiche die Datei mit dem bisherigen
              Stand im Depot oder einer früheren Dateizeile.
            </p>
            <p v-if="!plan.differences?.length">
              Die Einzelwerte sind nicht verfügbar. Prüfe die Referenzen im Transaktionsbuch.
            </p>
            <details v-for="diff in plan.differences" :key="diff.inputIndex" class="mt-2">
              <summary>
                Zeile {{ preview.sourceLines[diff.inputIndex] }} ·
                {{ diff.incoming.externalReference || diff.incoming.existingEntryId }} · Wird ausgelassen
              </summary>
              <table class="w-full table-fixed text-left mt-1">
                <thead>
                  <tr>
                    <th>Merkmal</th>
                    <th>Bisher</th>
                    <th>Datei</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="field in changedFields(diff)" :key="field.label">
                    <th scope="row">{{ field.label }}</th>
                    <td>{{ field.previous }}</td>
                    <td>{{ field.incoming }}</td>
                  </tr>
                </tbody>
              </table>
            </details>
          </div>
          <p v-if="preview.issues.length && (newRows || pendingRows)" class="text-sm">
            Teilimport möglich. Beim Bestätigen werden nur die neuen und vorgemerkten Buchungen übernommen.
          </p>
          <details v-if="preview.issues.length" class="import-issues" open>
            <summary>
              <UIcon name="i-lucide-triangle-alert" /> {{ preview.issues.length }}
              {{
                preview.issues.length === 1
                  ? 'Zeile konnte nicht gelesen werden'
                  : 'Zeilen konnten nicht gelesen werden'
              }}
            </summary>
            <ul>
              <li v-for="(item, index) in preview.issues" :key="index">Zeile {{ item.line }} · {{ item.message }}</li>
            </ul>
          </details>
        </div>

        <div v-if="!preview" class="import-format">
          <UIcon name="i-lucide-info" />
          <div>
            <strong>Trade Republic und Stockify-CSV</strong>
            <p>
              Gib bei Geldbuchungen in der Spalte „Währung“ oder „currency“ {{ baseCurrency }} an. Für die Vorschau
              senden wir den Dateinamen, die erkannten Instrumente und Buchungsdaten an den Server. Erst beim Bestätigen
              wird die Originaldatei in deinem Depot gespeichert.
            </p>
          </div>
        </div>
      </div>
    </template>

    <template #footer>
      <div class="import-actions">
        <UButton
          :label="uploadId || (preview && !newRows && !pendingRows) ? 'Schließen' : 'Abbrechen'"
          color="neutral"
          variant="outline"
          :disabled="saving"
          @click="open = false"
        />
        <UButton v-if="needsCheck" :loading="saving" @click="checkStatus">Buchungsstand prüfen</UButton>
        <UButton
          v-else-if="!preview || newRows || pendingRows"
          :label="
            uploadId
              ? 'Fehlende Buchungen übernehmen'
              : pendingRows
                ? 'Import und Vormerkung speichern'
                : newRows
                  ? `${numberFormat(newRows, 0)} ${newRows === 1 ? 'Buchung' : 'Buchungen'} importieren`
                  : 'Import abschließen'
          "
          icon="i-lucide-import"
          :disabled="!preview?.rows.length || !plan || loading || saving"
          :loading="saving"
          @click="commit"
        />
      </div>
    </template>
  </UModal>
</template>

<style scoped>
.import-content,
.import-preview {
  display: grid;
  gap: 1rem;
}
.import-drop {
  display: grid;
  width: 100%;
  justify-items: center;
  gap: 0.35rem;
  padding: 1.75rem 1rem;
  border: 1px dashed #c9c4ef;
  border-radius: 0.85rem;
  background: #fbfaff;
  color: var(--muted);
  font-size: 0.875rem;
  text-align: center;
  transition:
    background 0.15s,
    border-color 0.15s;
  cursor: pointer;
}
.import-drop:hover,
.import-drop.drop-active {
  background: #f1edff;
  border-color: var(--primary);
}
.import-drop strong,
.import-file strong,
.import-format strong {
  font-size: 0.9375rem;
  color: var(--ink);
}
.import-drop-icon {
  display: grid;
  place-content: center;
  width: 2.5rem;
  height: 2.5rem;
  border-radius: 0.7rem;
  background: #eeeaff;
  color: var(--primary);
  font-size: 1.125rem;
  flex: none;
}
.import-drop .import-drop-icon {
  margin-bottom: 0.2rem;
}
.import-file {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 0.75rem;
}
.import-file-name {
  display: flex;
  min-width: 0;
  gap: 0.65rem;
  align-items: center;
  overflow-wrap: anywhere;
}
.import-file p,
.import-format p {
  font-size: 0.875rem;
  line-height: 1.5;
  color: var(--muted);
  margin: 0;
}
.import-summary {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 0.5rem;
}
.import-stat {
  display: grid;
  align-content: start;
  padding: 0.55rem 0.65rem;
  border: 1px solid var(--line);
  border-radius: 0.65rem;
  background: var(--canvas);
  color: var(--muted);
}
.import-stat strong {
  font-size: 1.2rem;
  font-variant-numeric: tabular-nums;
  color: var(--ink);
}
.import-stat span {
  font-size: 0.8125rem;
  line-height: 1.25;
}
.import-stat.stat-new {
  border-color: #dbeee8;
  background: #eff9f5;
}
.import-stat.stat-new strong {
  color: var(--positive);
}
.import-destination,
.import-status {
  display: flex;
  align-items: flex-start;
  gap: 0.6rem;
  color: var(--ink);
  font-size: 0.875rem;
}
.import-destination > span,
.import-status > span {
  flex: none;
  margin-top: 0.18rem;
  color: var(--primary);
}
.import-destination p {
  margin: 0;
  color: var(--muted);
}
.number {
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.import-issues {
  padding: 0.8rem;
  border-radius: 0.7rem;
  background: #fff7e8;
  color: #84470e;
  font-size: 0.875rem;
  overflow-wrap: anywhere;
}
.import-issues strong {
  display: flex;
  align-items: center;
  gap: 0.35rem;
}
.import-issues summary {
  cursor: pointer;
  font-weight: 650;
}
.import-issues summary > span {
  vertical-align: -0.1em;
}
.import-issues ul {
  max-height: 9rem;
  overflow: auto;
  margin: 0.35rem 0;
  padding-left: 1.15rem;
  list-style: disc;
}
.import-issues p {
  margin: 0;
}
.import-format {
  display: flex;
  align-items: flex-start;
  gap: 0.6rem;
  padding: 0.75rem;
  border-radius: 0.7rem;
  background: var(--canvas);
}
.import-format > span {
  margin-top: 0.18rem;
  color: var(--primary);
  flex: none;
}
.import-actions {
  display: flex;
  justify-content: flex-end;
  gap: 0.5rem;
  width: 100%;
}
@media (max-width: 500px) {
  .import-actions,
  .import-file {
    flex-wrap: wrap;
  }
  .import-actions :deep(button) {
    white-space: normal;
  }
  .import-summary {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
