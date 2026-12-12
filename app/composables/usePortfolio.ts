import type { AssetPerformance } from '~/utils/investment-performance'
import type { TransactionDraft } from '~/utils/portfolio-data'
import type { CsvPreview } from '~/utils/transaction-csv'
import { stockifyApi } from '~/utils/stockify-api'
import { readPortfolioSummary, type ApiSummary } from '~/utils/portfolio-api-model'
import { authErrorStatus } from '~/composables/useAuth'

export function usePortfolio() {
  const auth = useAuth()
  const apiBase = useRuntimeConfig().public.apiBase.trim() || '/backend'
  const api = stockifyApi(apiBase, () => auth.user.value?.portfolioId)
  const toast = useToast()
  const serverBook = useState<Awaited<ReturnType<typeof api.snapshot>> | null>('portfolio-server-book', () => null)
  const serverSummary = useState<ApiSummary | null>('portfolio-server-summary', () => null)
  const snapshotOwner = useState<string | null>('portfolio-snapshot-owner', () => null)
  const backendStatus = useState<'idle' | 'loading' | 'ready' | 'error'>('portfolio-backend-status', () => 'idle')
  const syncGeneration = useState('portfolio-backend-generation', () => 0)
  const refreshing = useState('portfolio-backend-refreshing', () => false)
  const checking = useState('portfolio-backend-checking', () => false)
  const backendRevision = useState('portfolio-backend-revision', () => 0)

  const activeBook = computed(() => snapshotOwner.value === auth.user.value?.id ? serverBook.value : null)
  const activeSummary = computed(() => snapshotOwner.value === auth.user.value?.id ? serverSummary.value : null)
  const serverPortfolio = computed(() => activeSummary.value && activeBook.value
    ? readPortfolioSummary(activeSummary.value, activeBook.value.assets) : null)
  const assets = computed(() => serverPortfolio.value?.assets ?? activeBook.value?.assets ?? [])
  const transactions = computed(() => activeBook.value?.transactions ?? [])
  const watchlist = computed(() => activeBook.value?.watchlist ?? [])
  const lastBrokerImport = computed(() => activeBook.value?.lastImport ?? null)
  const investmentPerformance = computed(() => serverPortfolio.value?.performance ?? new Map<string, AssetPerformance>())

  function clearSnapshot() {
    snapshotOwner.value = null
    serverBook.value = null
    serverSummary.value = null
  }

  function resetPortfolio() {
    syncGeneration.value++
    refreshing.value = false
    clearSnapshot()
    backendStatus.value = 'idle'
  }

  function disconnect() {
    clearSnapshot()
    backendStatus.value = 'error'
  }

  async function refreshBackend() {
    const userId = auth.user.value?.id
    if (!userId) return resetPortfolio()
    const request = ++syncGeneration.value
    refreshing.value = true
    if (backendStatus.value !== 'ready') backendStatus.value = 'loading'

    try {
      const [book, summary] = await Promise.all([api.snapshot(), api.summary()])
      if (request !== syncGeneration.value || userId !== auth.user.value?.id) return
      serverBook.value = book
      serverSummary.value = summary
      snapshotOwner.value = userId
      backendStatus.value = 'ready'
      backendRevision.value++
    } catch (error) {
      if (request !== syncGeneration.value || userId !== auth.user.value?.id) return
      if (authErrorStatus(error) === 401) {
        resetPortfolio()
        auth.invalidate()
      } else {
        disconnect()
      }
    } finally {
      if (request === syncGeneration.value) refreshing.value = false
    }
  }

  function initializeBackend() {
    resetPortfolio()
    return refreshBackend()
  }

  async function checkBackend() {
    if (checking.value || refreshing.value) return
    const generation = syncGeneration.value
    checking.value = true

    const user = await auth.checkSession(true)
    checking.value = false

    // A snapshot started after this probe owns the newer connection state.
    if (generation !== syncGeneration.value) return
    if (auth.status.value === 'unavailable') disconnect()
    else if (user && backendStatus.value !== 'ready') await refreshBackend()
  }

  async function previewImport(preview: CsvPreview, filename: string) {
    return preview.rows.length
      ? api.submitImport(preview, filename, true)
      : { added: 0, duplicates: 0, conflicts: 0, pending: 0 }
  }

  async function importTransactions(preview: CsvPreview, filename: string, uploadId: string) {
    const result = await api.submitImport(preview, filename, false, uploadId)
    await refreshBackend()
    return result
  }

  async function addTransactions(rows: TransactionDraft[]) {
    for (const row of rows) await api.add(row)
    await refreshBackend()
    return { added: rows.length, duplicates: 0 }
  }

  async function removeTransaction(id: string, reason?: string) {
    await api.remove(id, reason)
    await refreshBackend()
    return true
  }

  async function toggleWatchlist(assetId: string) {
    try {
      await api.setWatched(assetId, !watchlist.value.includes(assetId))
      await refreshBackend()
      return true
    } catch {
      toast.add({ title: 'Watchlist konnte nicht gespeichert werden', color: 'error' })
      return false
    }
  }

  return {
    assets, catalogAssets: computed(() => activeBook.value?.assets ?? []), transactions, watchlist, lastBrokerImport, archiveUpload: api.archiveUpload, previewImport, importTransactions,
    apiBase,
    backendStatus, backendRevision, serverSummary: activeSummary, initializeBackend, checkBackend, refreshBackend, resetPortfolio,
    readAnnualComparison: api.annualComparison, readAnnualReport: api.annualReport, readHistory: api.history,
    investmentPerformance, addTransactions, removeTransaction, toggleWatchlist,
    positions: computed(() => serverPortfolio.value?.positions ?? []),
    cash: computed(() => serverPortfolio.value?.cash ?? null),
    marketValue: computed(() => serverPortfolio.value?.marketValue ?? null),
    totalValue: computed(() => serverPortfolio.value?.totalValue ?? null),
    invested: computed(() => serverPortfolio.value?.invested ?? null),
    totalProfit: computed(() => serverPortfolio.value?.totalProfit ?? null),
    dividends: computed(() => serverPortfolio.value?.dividends ?? null),
    fees: computed(() => serverPortfolio.value?.fees ?? null),
  }
}
