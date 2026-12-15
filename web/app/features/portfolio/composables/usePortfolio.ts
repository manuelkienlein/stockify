import type { AssetPerformance } from '~/features/portfolio/utils/investment-performance'
import { changeWatched } from '~/features/watchlist/utils/watchlist'
import { loadPortfolio, type PortfolioBook } from '~/features/portfolio/api/load-portfolio'
import type { TransactionDraft } from '~/shared/domain/portfolio-data'
import type { CsvPreview } from '~/features/transactions/utils/transaction-csv'
import { stockifyApi } from '~/features/portfolio/api/stockify-api'
import { readPortfolioSummary, type ApiSummary } from '~/features/portfolio/api/portfolio-api-model'
import { authErrorStatus } from '~/features/auth/composables/useAuth'

export function usePortfolio() {
  const auth = useAuth()
  const apiBase = useApiBase()
  const { baseCurrency } = usePortfolioCurrency()
  const api = stockifyApi(
    apiBase,
    () => auth.user.value?.portfolioId,
    () => baseCurrency.value,
  )
  const toast = useToast()
  const { catalog, invalidateCatalog, lookup } = useInstrumentCatalog()
  const pendingWatchlist = useState<string[]>('watchlist-pending', () => [])
  const serverBook = useState<PortfolioBook | null>('portfolio-server-book', () => null)
  const serverSummary = useState<ApiSummary | null>('portfolio-server-summary', () => null)
  const snapshotOwner = useState<string | null>('portfolio-snapshot-owner', () => null)
  const backendStatus = useState<'idle' | 'loading' | 'ready' | 'error'>('portfolio-backend-status', () => 'idle')
  const syncGeneration = useState('portfolio-backend-generation', () => 0)
  const refreshing = useState('portfolio-backend-refreshing', () => false)
  const stale = useState('portfolio-stale', () => false)
  const checking = useState('portfolio-backend-checking', () => false)
  const backendRevision = useState('portfolio-backend-revision', () => 0)

  const activeBook = computed(() => (snapshotOwner.value === auth.user.value?.portfolioId ? serverBook.value : null))
  const activeSummary = computed(() =>
    snapshotOwner.value === auth.user.value?.portfolioId ? serverSummary.value : null,
  )
  const serverPortfolio = computed(() =>
    activeSummary.value && activeBook.value ? readPortfolioSummary(activeSummary.value, activeBook.value.assets) : null,
  )
  const assets = computed(() => serverPortfolio.value?.assets ?? activeBook.value?.assets ?? [])
  const recentTransactions = computed(() => activeBook.value?.recent ?? [])
  const overview = computed(() => activeBook.value?.overview)
  const watchlist = computed(() => activeBook.value?.watchlist ?? [])
  const investmentPerformance = computed(
    () => serverPortfolio.value?.performance ?? new Map<string, AssetPerformance>(),
  )

  function clearSnapshot() {
    stale.value = false
    invalidateCatalog()
    pendingWatchlist.value = []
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
    // Preserve the active form during a transient outage, only for the current account.
    if (activeBook.value) {
      stale.value = true
      return
    }
    clearSnapshot()
    backendStatus.value = 'error'
  }

  async function refreshBackend() {
    invalidateCatalog()
    await refreshPortfolio(true)
  }

  async function refreshPortfolio(reload = false) {
    const userId = auth.user.value?.id
    const portfolioId = auth.user.value?.portfolioId
    if (!userId || !portfolioId) return resetPortfolio()
    const request = ++syncGeneration.value
    refreshing.value = true
    if (backendStatus.value !== 'ready') backendStatus.value = 'loading'

    try {
      const previous = activeBook.value
      const originalWatchlist = previous?.watchlist
      const { book, summary } = await loadPortfolio(api, lookup, reload ? null : previous)
      if (
        request !== syncGeneration.value ||
        userId !== auth.user.value?.id ||
        portfolioId !== auth.user.value?.portfolioId
      )
        return
      // An acknowledged watchlist mutation can finish while the other reads are running.
      if (activeBook.value && originalWatchlist !== activeBook.value.watchlist) {
        book.watchlist = activeBook.value.watchlist
      }
      serverBook.value = book
      serverSummary.value = summary
      snapshotOwner.value = portfolioId
      stale.value = false
      backendStatus.value = 'ready'
      backendRevision.value++
    } catch (error) {
      if (
        request !== syncGeneration.value ||
        userId !== auth.user.value?.id ||
        portfolioId !== auth.user.value?.portfolioId
      )
        return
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
    return refreshPortfolio()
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
    else if (user && (stale.value || backendStatus.value !== 'ready')) await refreshPortfolio(true)
  }

  async function previewImport(preview: CsvPreview, filename: string) {
    return preview.rows.length
      ? api.submitImport(preview, filename, true)
      : { added: 0, duplicates: 0, conflicts: 0, pending: 0, differences: [] }
  }

  async function importTransactions(preview: CsvPreview, filename: string, uploadId: string) {
    const result = await api.submitImport(preview, filename, false, uploadId)
    invalidateCatalog()
    await refreshPortfolio()
    return result
  }

  async function addTransactions(rows: TransactionDraft[]) {
    for (const row of rows) await api.add(row)
    await refreshPortfolio()
    return { added: rows.length, duplicates: 0 }
  }

  async function removeTransaction(id: string, reason?: string) {
    await api.remove(id, reason)
    await refreshPortfolio()
    return true
  }

  async function toggleWatchlist(assetId: string) {
    const owner = snapshotOwner.value
    if (!owner || !activeBook.value || pendingWatchlist.value.includes(assetId)) return false
    pendingWatchlist.value.push(assetId)
    try {
      await changeWatched(
        api,
        assetId,
        () => watchlist.value,
        (ids) => {
          if (activeBook.value && snapshotOwner.value === owner) activeBook.value.watchlist = ids
        },
      )
      return snapshotOwner.value === owner
    } catch {
      toast.add({ title: 'Watchlist konnte nicht gespeichert werden', color: 'error' })
      return false
    } finally {
      if (snapshotOwner.value === owner) pendingWatchlist.value = pendingWatchlist.value.filter((id) => id !== assetId)
    }
  }

  return {
    assets,
    catalogAssets: computed(() => catalog.value ?? activeBook.value?.assets ?? []),
    recentTransactions,
    overview,
    watchlist,
    readTransactions: api.transactions,
    readTransactionPage: api.transactionPage,
    readLatestImport: api.latestImport,
    archiveUpload: api.archiveUpload,
    importStatus: api.importStatus,
    previewImport,
    importTransactions,
    apiBase,
    backendStatus,
    stale,
    backendRevision,
    serverSummary: activeSummary,
    initializeBackend,
    checkBackend,
    refreshBackend,
    resetPortfolio,
    readAnnualComparison: api.annualComparison,
    readAnnualReport: api.annualReport,
    readHistory: api.history,
    investmentPerformance,
    addTransactions,
    removeTransaction,
    toggleWatchlist,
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
