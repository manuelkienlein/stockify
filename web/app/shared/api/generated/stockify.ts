// Generated from META-INF/openapi.json by npm run api:generate. Do not edit.

export type AccessToken = {
  createdAt: Instant
  expiresAt: Instant | null
  id: UUID
  name: string
  role: Role
}

export type Action = {
  exDate: LocalDate
  id: UUID
  instrumentId: string
  name: string
  newUnits: number
  oldUnits: number
  source: string
}

export type ActionInput = {
  exDate: LocalDate
  instrumentId: string
  newUnits: number
  oldUnits: number
  source: string
}

export type AnnualComparison = {
  change: Decimal | null
  changePct: Decimal | null
  closingValue: Decimal | null
  completeYear: boolean
  deposits: Decimal
  netContributions: Decimal
  priceProfit: Decimal | null
  returnPct: Decimal | null
  staleFx: boolean
  staleMarketPrice: boolean
  taxPaid: Decimal
  taxRefunded: Decimal
  through: LocalDate
  withdrawals: Decimal
  year: number
}

export type AnnualReport = {
  closingCash: Decimal
  completeYear: boolean
  currency: string
  months: Array<Month>
  openingCash: Decimal
  portfolioId: string
  realizedProfitComplete: boolean
  realizedTrades: Array<RealizedTrade>
  through: LocalDate
  totals: Totals
  warnings: Array<Warning>
  year: number
}

export type ApplySplit = {
  expectedUnits: Decimal
}

export type AssetResult = {
  basisComplete: boolean
  buyCosts: Decimal
  dividendQuantities: Record<string, Decimal>
  dividends: Decimal
  fees: Decimal
  instrumentId: string
  interest: Decimal
  openLots: Array<OpenLot>
  quantity: Decimal
  realizedProfit: Decimal
  soldProceeds: Decimal
  splits: Array<SplitAdjustment>
  taxPaid: Decimal
  taxRefunded: Decimal
  totalProfit: Decimal | null
  tradeFees: Decimal
  unrealizedProfit: Decimal | null
}

export type BatchRequest = {
  instrumentIds: Array<string>
  mode: Mode
  source?: SyncSource
}

export type BatchRun = {
  currentId: string | null
  finishedAt: Instant | null
  id: UUID
  instrumentIds: Array<string>
  mode: Mode
  outcomes: Array<Outcome>
  source: SyncSource | null
  startedAt: Instant
  state: BatchState
  stopReason: string | null
  waitingUntil: Instant | null
}

export type BatchState = "RUNNING" | "FINISHED" | "STOPPED"

export type BookingType = "BUY" | "SELL" | "DIVIDEND" | "INTEREST" | "DEPOSIT" | "WITHDRAWAL" | "FEE" | "TAX" | "TAX_REFUND" | "SPLIT"

export type CatalogExchangeData = "COUNTRIES" | "CURRENCIES" | "SECTORS" | "INDUSTRIES" | "EXCHANGES" | "PROVIDERS" | "ORGANIZATIONS" | "INSTRUMENTS" | "PRICES" | "REPORTS" | "VALUATIONS" | "SPLITS" | "FX_RATES"

export type CatalogSelection = {
  catalog: RemoteCatalog
  local: Array<string>
  management: boolean
  pending: Array<string>
  subscription: MarketDataSelection
}

export type CatalogValuation = {
  date: LocalDate
  peTtm: Decimal
  source: string
}

export type Changes = {
  changed: number
}

export type Comparison = {
  closeAfter: Decimal
  closeBefore: Decimal
  currency: string
  instrumentId: string
  peAfter: Decimal
  peBefore: Decimal
}

export type Country = {
  code: string
  name: string
}

export type Credentials = {
  email: string
  password: string
}

export type Currency = {
  code: string
  name: string
  symbol?: string | null
}

export type CurrencyOption = {
  code: string
  name: string
  symbol: string | null
}

export type DataProvider = {
  code: string
  name: string
}

export type DatasetSummary = {
  added: number
  dataset: CatalogExchangeData
  skipped: number
  updated: number
}

export type Decimal = string

export type Entry = {
  amount: Decimal
  corporateActionId: UUID | null
  currency: string
  date: LocalDate
  externalReference: string | null
  fee: Decimal
  id: UUID
  importBatchId: UUID | null
  instrumentId: string | null
  note: string | null
  portfolioId: string
  quantity: Decimal | null
  sequence: number
  settlement: Settlement | null
  source: Source
  timestamp: OffsetDateTime | null
  type: BookingType
  unitPrice: Decimal | null
}

export type EntryInput = {
  amount?: Decimal | null
  currency?: string | null
  date: LocalDate
  existingEntryId?: UUID | null
  externalReference?: string | null
  fee?: Decimal | null
  instrumentId?: string | null
  note?: string | null
  quantity?: Decimal | null
  timestamp?: OffsetDateTime | null
  type: BookingType
  unitPrice?: Decimal | null
}

export type EntryPage = {
  items: Array<Entry>
  limit: number
  netAmount: Decimal
  offset: number
  total: number
}

export type EodhdSchedule = {
  enabled: boolean
  instrumentId: string
}

export type Exchange = {
  code: string
  mic?: string | null
  name?: string | null
}

export type Failure = {
  code: string
  dataset: string
  message: string
}

export type FeedInterval = {
  interval: string
}

export type FiscalPeriod = "FY" | "Q1" | "Q2" | "Q3" | "Q4"

export type ForeignBooking = {
  booking: EntryInput
  exchangeRate: Decimal
}

export type Fundamentals = {
  bookValuePerShare: string | null
  companyPublishedOn: LocalDate | null
  companyRevision: string | null
  corrected: boolean
  currency: string
  dividendPerShare: string | null
  dividendYield: string | null
  eps: string | null
  fiscalPeriod: FiscalPeriod
  fiscalYear: number
  freeCashFlow: string | null
  freeCashFlowMargin: string | null
  instrumentId: string
  netIncome: string | null
  netMargin: string | null
  operatingIncome: string | null
  operatingMargin: string | null
  pe: string | null
  periodEnd: LocalDate
  periodEndClose: string | null
  priceBook: string | null
  publishedOn: LocalDate | null
  revenue: string | null
  revenueGrowth: string | null
  sharePublishedOn: LocalDate | null
  shareRevision: string | null
  source: string
  totalAssets: string | null
  yearEndPe: string | null
}

export type FundamentalsBatchInput = {
  expectedRevision: number | string
  periods: Array<FundamentalsInput>
  scope?: ReportScope | null
  source: string
}

export type FundamentalsBatchResult = {
  upserted: number
}

export type FundamentalsInput = {
  bookValuePerShare?: Decimal | null
  currency: string
  dividendPerShare?: Decimal | null
  dividendYield?: Decimal | null
  documentRefs?: string | null
  eps?: Decimal | null
  fiscalPeriod: FiscalPeriod
  fiscalYear: number
  freeCashFlow?: Decimal | null
  freeCashFlowMargin?: Decimal | null
  netIncome?: Decimal | null
  netMargin?: Decimal | null
  operatingIncome?: Decimal | null
  operatingMargin?: Decimal | null
  pe?: Decimal | null
  periodEnd: LocalDate
  periodStart?: LocalDate | null
  priceBook?: Decimal | null
  publishedOn?: LocalDate | null
  revenue?: Decimal | null
  revenueGrowth?: Decimal | null
  totalAssets?: Decimal | null
}

export type FxConversion = {
  currency: string
  exchangeRate: Decimal
  originalPrice: Decimal
  rateDate: LocalDate
  source: string
}

export type History = {
  from: LocalDate
  points: Array<HistoryPoint>
  statistics: HistoryStatistics
  to: LocalDate
  warnings: Array<Warning>
}

export type HistoryPoint = {
  cash: Decimal
  complete: boolean
  date: LocalDate
  dividends: Decimal
  drawdownPct: Decimal | null
  interest: Decimal
  marketValue: Decimal | null
  netContributions: Decimal
  returnPct: Decimal | null
  value: Decimal | null
}

export type HistoryStatistics = {
  closingValue: Decimal | null
  incompleteDays: number
  maxDrawdown: Decimal | null
  netFlows: Decimal
  openingValue: Decimal | null
  profit: Decimal | null
  returnPct: Decimal | null
  volatility: Decimal | null
  volatilityMonths: number
}

export type Identifier = {
  brokerId: string
  isin?: string | null
  name: string
  source: string
}

export type ImportBatch = {
  added: number
  conflicts: number
  duplicates: number
  filename: string
  hasOriginal: boolean
  id: UUID
  portfolioId: string
  receivedAt: OffsetDateTime
  source: Source
  status: string
}

export type ImportConflict = {
  incoming: EntryInput
  inputIndex: number
  previous: EntryInput
}

export type ImportInput = {
  filename: string
  instruments?: Array<InstrumentInput> | null
  source: "CSV" | "TRADE_REPUBLIC"
  transactions: Array<EntryInput>
  uploadId?: UUID | null
}

export type ImportMatch = {
  confirmed: boolean
  identifier: Identifier
  instrumentId?: string | null
}

export type ImportPreview = {
  issuer: string
  periods: Array<FundamentalsInput>
  previewId: string
  source: string
}

export type ImportRequest = {
  cik?: string | null
  provider: Provider
  source?: SyncSource
}

export type ImportResult = {
  added: number
  batchId: UUID | null
  conflictReferences: Array<string>
  conflicts: number
  differences: Array<ImportConflict>
  duplicates: number
  pending: number
  pendingId: UUID | null
}

export type ImportSelection = {
  periods: Array<PeriodKey>
  previewId: string
}

export type Industry = {
  code: string
  name: string
  sectorCode?: string | null
}

export type IndustryOption = {
  code: string | null
  name: string
  sector: string | null
}

export type Instant = string

export type Instrument = {
  close: Decimal | null
  country: string | null
  createdAt: Instant
  currency: string
  dailyChangePct: Decimal | null
  description: string | null
  id: string
  isin: string | null
  kind: InstrumentKind
  name: string
  peTtm: Decimal | null
  quoteCurrency: string | null
  quoteDate: LocalDate | null
  quoteSource: string | null
  sector: string | null
  symbol: string
}

export type InstrumentInput = {
  country?: string | null
  currency: string
  id: string
  isin?: string | null
  kind: InstrumentKind
  name: string
  sector?: string | null
  symbol: string
}

export type InstrumentKind = "STOCK" | "ETF" | "BOND_ETF" | "FUND" | "ETC" | "CRYPTO"

export type InstrumentStatus = {
  availableModes: Array<Mode>
  directModes: Array<Mode>
  instrument: MarketData
}

export type IssuedToken = {
  secret: string
  token: AccessToken
}

export type ItemState = "SAVED" | "NO_DATA" | "FAILED"

export type LedgerOverview = {
  buys: Decimal
  firstBookingDate: LocalDate | null
  income: Decimal
  instrumentIds: Array<string>
  sales: Decimal
  total: number
  years: Array<number>
}

export type LocalDate = string

export type MarketData = {
  ambiguousSecCik: boolean
  id: string
  isin: string | null
  kind: InstrumentKind
  lastReportImport: Instant | null
  latestAnnualReport: LocalDate | null
  latestProviderQuote: LocalDate | null
  latestQuarterlyReport: LocalDate | null
  latestQuote: Quote | null
  name: string
  providerCurrency: string | null
  providerSymbol: string | null
  scheduled: boolean
  secCik: string | null
  symbol: string
}

export type MarketDataBudget = {
  blockedUntil: string | null
  dailyLimit: number
  fundamentalUnits: number
  priceUnits: number
  remaining: number
  reserve: number
  unitsUsedToday: number
}

export type MarketDataSchedule = {
  dataset: "prices" | "fx" | "fundamentals" | "metadata"
  deferred: number
  enabled: boolean
  failedRuns: number
  lastFailure: string | null
  lastSuccessfulRun: string | null
  nextScheduledAt: string | null
  partial: number
  provider: "eodhd" | "ecb" | "sec"
  queued: number
  running: number
}

export type MarketDataSelection = {
  all: boolean
  currencies: Array<string>
  dataset: MarketDataset
  instruments: Array<string>
  pairs: Array<string>
}

export type MarketDataStatus = {
  activePriceFeeds: number
  asOf: string
  duePriceFeeds: number
  dueSplitChecks: number
  eodhd: MarketDataBudget
  stalePriceFeeds: number
  sync: Array<MarketDataSchedule>
}

export type MarketDataset = "ALL" | "CATALOG" | "PRICES" | "SPLITS" | "REPORTS" | "FX"

export type Mode = "PRICES" | "SEC_REPORTS" | "EODHD_REPORTS"

export type Month = {
  month: number
  totals: Totals
}

export type NewListing = {
  currency: string
  exchange: string
  instrumentId: number
  symbol: string
}

export type NewOrganization = {
  countryCode?: string
  description?: string
  industryName?: string
  name: string
  secCik?: string
  website?: string
}

export type NewSecurity = {
  assetCode?: string
  benchmark?: string
  countryCode?: string
  description?: string
  distribution?: string
  expenseRatioPct?: string
  isin?: string
  kind: string
  name: string
  organizationId?: number
  replication?: string
  sectorCode?: string
  ticker?: string
  wkn?: string
}

export type Notification = {
  body: string
  createdAt: string
  id: string
  readAt: string | null
  title: string
  type: NotificationType
}

export type NotificationDraft = {
  body: string
  title: string
  type: NotificationType
}

export type NotificationReadState = {
  read: boolean
}

export type NotificationType = "MESSAGE" | "SYSTEM" | "PRICE_ALERT" | "IMPORT"

export type OffsetDateTime = string

export type OpenLot = {
  date: LocalDate
  quantity: Decimal
  returnPct: Decimal | null
  unitCost: Decimal
  unrealizedProfit: Decimal | null
}

export type Organization = {
  country: string | null
  countryCode: string | null
  description: string | null
  id: UUID
  industry: string | null
  industryCode: string | null
  name: string
  secCik: string | null
}

export type OrganizationInput = {
  countryCode?: string | null
  description?: string | null
  industryCode?: string | null
  name: string
  secCik?: string | null
}

export type Outcome = {
  instrumentId: string
  latestPriceDate: LocalDate | null
  message: string | null
  saved: number
  state: ItemState
}

export type Overview = {
  eodhd: Snapshot
  eodhdConfigured: boolean
  instruments: Array<InstrumentStatus>
  latest: BatchRun | null
  marketData: PullStatus | null
  nextPriceAt: string | null
  secConfigured: boolean
}

export type PageFundamentals = {
  items: Array<Fundamentals>
  limit: number
  offset: number
  total: number
}

export type PageInstrument = {
  items: Array<Instrument>
  limit: number
  offset: number
  total: number
}

export type PagePrice = {
  items: Array<Price>
  limit: number
  offset: number
  total: number
}

export type PageProfile = {
  items: Array<Profile>
  limit: number
  offset: number
  total: number
}

export type PasswordChange = {
  currentPassword: string
  newPassword: string
}

export type PendingSummary = {
  bookings: number
  filename: string
  id: UUID
  matched: number
  unresolved: number
}

export type PeriodKey = {
  currency: string
  fiscalPeriod: FiscalPeriod
  fiscalYear: number
}

export type Portfolio = {
  baseCurrency: string
  createdAt: OffsetDateTime
  id: string
  name: string
}

export type PortfolioInput = {
  baseCurrency: string
  id: string
  name: string
}

export type PortfolioName = {
  name: string
}

export type PortfolioPreferences = {
  baseCurrency: string
  displayCurrency: string | null
  exchangeRate: Decimal | null
  name: string
  portfolioId: string
  rateDate: LocalDate | null
  source: string | null
}

export type PortfolioSelection = {
  displayCurrency: string | null
  portfolioId: string
}

export type Position = {
  basisComplete: boolean
  costBasis: Decimal | null
  instrumentId: string
  kind: string
  marketValue: Decimal | null
  name: string
  quantity: Decimal
  realizedProfit: Decimal
  symbol: string
  unrealizedProfit: Decimal | null
  valuation: Valuation | null
}

export type Price = {
  adjustedClose: string | null
  close: string
  currency: string
  date: LocalDate
  high: string | null
  instrumentId: string
  low: string | null
  open: string | null
  recordedAt: Instant | null
  source: string
  splitAdjustedClose: string
  volume: string | null
}

export type PriceAlert = {
  id: string
  instrumentId: string
  name: string
  quote: PriceAlertQuote
  rule: PriceAlertRule
  symbol: string
  threshold: string
  triggeredAt: string | null
}

export type PriceAlertInput = {
  currency: string
  instrumentId: string
  rule: PriceAlertRule
  threshold: string
}

export type PriceAlertQuote = {
  close: string | null
  currency: string
  date: string | null
  peak: string | null
}

export type PriceAlertRule = "AT_OR_ABOVE" | "AT_OR_BELOW" | "DRAWDOWN"

export type PriceBatchInput = {
  currency: string
  prices: Array<PriceInput>
  source: string
}

export type PriceBatchResult = {
  upserted: number
}

export type PriceFeed = {
  currency: string
  id: string
  latestQuoteDate?: string | null
  mic?: string | null
  preferred: boolean
  provider: string
  providerSymbol?: string | null
  symbol?: string | null
  venue?: string | null
}

export type PriceFeedPreference = {
  feedId: string
}

export type PriceInput = {
  adjustedClose?: Decimal | null
  close: Decimal
  date: LocalDate
  high?: Decimal | null
  low?: Decimal | null
  open?: Decimal | null
  recordedAt?: OffsetDateTime | null
  volume?: Decimal | null
}

export type ProblemDetail = {
  detail: string
  instance: string
  status: number
  title: string
  type: string
}

export type Profile = {
  benchmark?: string | null
  companyDescription?: string | null
  description?: string | null
  distribution?: string | null
  expenseRatio?: Decimal | null
  industry?: string | null
  instrument: InstrumentInput
  issuer?: string | null
  issuerCountry?: string | null
  issuerId?: UUID | null
  providerSymbol?: string | null
  quoteCurrency?: string | null
  replication?: string | null
  secCik?: string | null
  syncEnabled?: boolean
  syncFundamentals?: boolean
}

export type Provider = "SEC" | "EODHD"

export type ProviderRequest = {
  dataset: string
  from?: string
  isin?: string
  provider?: string
  symbol?: string
  to?: string
}

export type PullStage = "DOWNLOADING" | "IMPORTING"

export type PullState = "IDLE" | "QUEUED" | "RUNNING" | "SUCCEEDED" | "FAILED"

export type PullStatus = {
  changed: number
  error: string | null
  finishedAt: string | null
  full: boolean
  nextScheduledAt: string | null
  scheduledFull: boolean
  stage: PullStage | null
  startedAt: string | null
  state: PullState
  watermark: string | null
}

export type Quote = {
  close: string
  currency: string
  date: LocalDate
  source: string
}

export type Rate = {
  baseCurrency: string
  date: LocalDate
  quoteCurrency: string
  rate: string
  source: string
}

export type RateInput = {
  date: LocalDate
  rate: Decimal
}

export type RatesInput = {
  baseCurrency: string
  quoteCurrency: string
  rates: Array<RateInput>
  source: string
}

export type RealizedTrade = {
  cost: Decimal
  date: LocalDate
  instrumentId: string
  proceeds: Decimal
  profit: Decimal
  quantity: Decimal
  transactionId: UUID
}

export type Reference = {
  code: string | null
  name: string
}

export type References = {
  countries: Array<Reference>
  currencies: Array<CurrencyOption>
  industries: Array<IndustryOption>
  sectors: Array<Reference>
}

export type RemoteCatalog = {
  currencies: Array<RemoteCurrency>
  instruments: Array<RemoteInstrument>
  pairs: Array<RemotePair>
}

export type RemoteCurrency = {
  code: string
  fxEnabled: boolean
  name?: string
}

export type RemoteFeed = {
  interval?: string
  provider: string
  providerSymbol?: string
}

export type RemoteInstrument = {
  activeFeeds?: number
  currency: string
  exchange?: string
  id: number
  key: string
  kind: string
  lastPriceSync?: string
  latestQuote?: RemoteQuote
  name: string
  organizationId?: number
  symbol: string
  wkn?: string
}

export type RemoteJob = {
  createdAt: string
  id: number
  request: ProviderRequest
  rowsWritten: number
  status: string
}

export type RemoteListing = {
  currency: string
  exchange: string
  feeds: Array<RemoteFeed>
  id: number
  symbol: string
}

export type RemoteOrganization = {
  countryCode?: string
  description?: string
  id: number
  industryName?: string
  name: string
  secCik?: string
  website?: string
}

export type RemotePair = {
  date: string
  pair: string
  rate: string
  source: string
}

export type RemoteQuote = {
  close: string
  currency: string
  date: string
  exchange: string
  source: string
  updatedAt: string
}

export type ReportScope = "COMPANY" | "SHARE"

export type Request = {
  from?: LocalDate
  fundamentals?: boolean
  source?: SyncSource
  to?: LocalDate
}

export type Revision = {
  documents: string | null
  id: string
  origin: string
  periodStart: LocalDate | null
  publishedOn: LocalDate | null
  recordedAt: Instant
  scope: string
  values: Record<string, string>
  version: number
}

export type Role = "USER" | "ADMIN"

export type Run = {
  failure: Failure | null
  finishedAt: Instant | null
  from: LocalDate
  fundamentalsUpserted: number
  latestPriceDate: LocalDate | null
  pricesUpserted: number
  splitsUpserted: number
  startedAt: Instant
  state: State
  to: LocalDate
}

export type Sector = {
  code: string
  name: string
}

export type Selection = {
  ids: Array<string>
  includeDependencies?: boolean
  parts?: Array<CatalogExchangeData>
}

export type Settlement = {
  amount: Decimal
  currency: string
  exchangeRate: Decimal
  fee: Decimal
  unitPrice: Decimal | null
}

export type Snapshot = {
  blockedUntil: Instant | null
  callsRemaining: number
  dailyCalls: number
  fundamentalsCost: number
  nextMinuteRequestAt: Instant | null
  pricesCost: number
  requestsLastMinute: number
  requestsPerMinute: number
  resetsAt: Instant
}

export type Source = "MANUAL" | "TRADE_REPUBLIC" | "CSV"

export type Split = {
  actionId: UUID
  afterUnits: string
  beforeUnits: string
  entryId: UUID | null
  exDate: LocalDate
  instrumentId: string
  newUnits: number
  oldUnits: number
  source: string
  state: string
}

export type SplitAdjustment = {
  afterUnits: Decimal
  beforeUnits: Decimal
  date: LocalDate
  inCatalog: boolean
  transactionId: UUID | null
}

export type State = "RUNNING" | "SUCCESS" | "NO_DATA" | "PARTIAL" | "FAILED"

export type Status = {
  eodhdConfigured: boolean
  fundamentalsEnabled: boolean
  instrumentId: string
  lastRun: Run | null
  marketDataConfigured: boolean
  marketDataEligible: boolean
  quoteCurrency: string | null
  secConfigured: boolean
  source: string | null
  symbol: string | null
}

export type SubscriptionChange = {
  previous: MarketDataSelection
  selection: MarketDataSelection
}

export type Summary = {
  asOf: LocalDate
  assetResults: Array<AssetResult>
  cash: Decimal
  currency: string
  dividends: Decimal
  fees: Decimal
  interest: Decimal
  marketValue: Decimal | null
  netContributions: Decimal
  portfolioId: string
  positions: Array<Position>
  realizedProfit: Decimal
  realizedProfitComplete: boolean
  realizedTrades: Array<RealizedTrade>
  taxPaid: Decimal
  taxRefunded: Decimal
  totalValue: Decimal | null
  unrealizedProfit: Decimal | null
  valuationComplete: boolean
  warnings: Array<Warning>
}

export type SyncJobSummary = {
  completed: number
  failed: number
  finishedAt: Instant | null
  id: UUID
  mode: Mode
  scheduled: boolean
  source: SyncSource | null
  startedAt: Instant
  state: BatchState
  total: number
}

export type SyncSource = "MARKET_DATA" | "DIRECT"

export type TokenInput = {
  lifetime?: TokenLifetime
  name: string
  role?: Role
}

export type TokenLifetime = "P7D" | "P30D" | "P90D" | "P1Y" | "P3Y" | "P5Y" | "UNLIMITED"

export type Totals = {
  deposits: Decimal
  dividends: Decimal
  fees: Decimal
  interest: Decimal
  netCashChange: Decimal
  netContributions: Decimal
  realizedProfit: Decimal
  taxPaid: Decimal
  taxRefunded: Decimal
  tradeCount: number
  transactionCount: number
  withdrawals: Decimal
}

export type UUID = string

export type Upload = {
  id: UUID
}

export type User = {
  email: string
  id: UUID
  portfolioId: string
  role: Role
}

export type UserCreation = {
  email: string
  password: string
  role?: Role
}

export type UserUpdate = {
  email: string
  role: Role
}

export type Valuation = {
  date: LocalDate
  fx: FxConversion | null
  kind: "MARKET" | "TRADE"
  price: Decimal
  source: string
  splitAdjusted: boolean
}

export type VoidRequest = {
  reason?: string | null
}

export type Warning = {
  code: string
  date: LocalDate
  instrumentId: string | null
  quantity: Decimal | null
  transactionId: UUID | null
}

export const operations = {
  getMarketDataOverview: { method: 'GET', path: '/api/v1/admin/market-data' },
  getRemoteCatalog: { method: 'GET', path: '/api/v1/admin/market-data/catalog' },
  pullMarketSelection: { method: 'POST', path: '/api/v1/admin/market-data/catalog/pull' },
  changeMarketSubscription: { method: 'POST', path: '/api/v1/admin/market-data/catalog/subscription' },
  saveMarketSubscription: { method: 'PUT', path: '/api/v1/admin/market-data/catalog/subscription' },
  setEodhdSchedule: { method: 'PUT', path: '/api/v1/admin/market-data/eodhd-schedule' },
  createRemoteInstrument: { method: 'POST', path: '/api/v1/admin/market-data/management/instruments' },
  deleteRemoteInstrument: { method: 'DELETE', path: '/api/v1/admin/market-data/management/instruments/{id}' },
  getRemoteInstrument: { method: 'GET', path: '/api/v1/admin/market-data/management/instruments/{id}' },
  updateRemoteInstrument: { method: 'PUT', path: '/api/v1/admin/market-data/management/instruments/{id}' },
  listRemoteListings: { method: 'GET', path: '/api/v1/admin/market-data/management/instruments/{id}/listings' },
  listRemoteJobs: { method: 'GET', path: '/api/v1/admin/market-data/management/jobs' },
  startRemoteJob: { method: 'POST', path: '/api/v1/admin/market-data/management/jobs' },
  createRemoteListing: { method: 'POST', path: '/api/v1/admin/market-data/management/listings' },
  deleteRemoteListing: { method: 'DELETE', path: '/api/v1/admin/market-data/management/listings/{id}' },
  deleteRemoteFeed: { method: 'DELETE', path: '/api/v1/admin/market-data/management/listings/{id}/feeds/{symbol}' },
  saveRemoteFeed: { method: 'PUT', path: '/api/v1/admin/market-data/management/listings/{id}/feeds/{symbol}' },
  listRemoteOrganizations: { method: 'GET', path: '/api/v1/admin/market-data/management/organizations' },
  createRemoteOrganization: { method: 'POST', path: '/api/v1/admin/market-data/management/organizations' },
  deleteRemoteOrganization: { method: 'DELETE', path: '/api/v1/admin/market-data/management/organizations/{id}' },
  updateRemoteOrganization: { method: 'PUT', path: '/api/v1/admin/market-data/management/organizations/{id}' },
  getMarketDataPull: { method: 'GET', path: '/api/v1/admin/market-data/pull' },
  pullMarketData: { method: 'POST', path: '/api/v1/admin/market-data/pull' },
  listMarketDataRuns: { method: 'GET', path: '/api/v1/admin/market-data/runs' },
  createMarketDataRun: { method: 'POST', path: '/api/v1/admin/market-data/runs' },
  getMarketDataRun: { method: 'GET', path: '/api/v1/admin/market-data/runs/{runId}' },
  getMarketDataStatus: { method: 'GET', path: '/api/v1/admin/market-data/status' },
  getOperationalMetrics: { method: 'GET', path: '/api/v1/admin/metrics' },
  listCorporateActions: { method: 'GET', path: '/api/v1/catalog/corporate-actions' },
  createCorporateAction: { method: 'POST', path: '/api/v1/catalog/corporate-actions' },
  deleteCorporateAction: { method: 'DELETE', path: '/api/v1/catalog/corporate-actions/{id}' },
  listCountries: { method: 'GET', path: '/api/v1/catalog/countries' },
  createCountry: { method: 'POST', path: '/api/v1/catalog/countries' },
  deleteCountry: { method: 'DELETE', path: '/api/v1/catalog/countries/{code}' },
  getCountry: { method: 'GET', path: '/api/v1/catalog/countries/{code}' },
  replaceCountry: { method: 'PUT', path: '/api/v1/catalog/countries/{code}' },
  listCurrencies: { method: 'GET', path: '/api/v1/catalog/currencies' },
  createCurrency: { method: 'POST', path: '/api/v1/catalog/currencies' },
  deleteCurrency: { method: 'DELETE', path: '/api/v1/catalog/currencies/{code}' },
  getCurrency: { method: 'GET', path: '/api/v1/catalog/currencies/{code}' },
  replaceCurrency: { method: 'PUT', path: '/api/v1/catalog/currencies/{code}' },
  exportCatalog: { method: 'POST', path: '/api/v1/catalog/exchange/export/{format}' },
  importCatalog: { method: 'POST', path: '/api/v1/catalog/exchange/import/{format}' },
  getCatalogTemplates: { method: 'GET', path: '/api/v1/catalog/exchange/templates.zip' },
  listExchanges: { method: 'GET', path: '/api/v1/catalog/exchanges' },
  createExchange: { method: 'POST', path: '/api/v1/catalog/exchanges' },
  deleteExchange: { method: 'DELETE', path: '/api/v1/catalog/exchanges/{code}' },
  getExchange: { method: 'GET', path: '/api/v1/catalog/exchanges/{code}' },
  replaceExchange: { method: 'PUT', path: '/api/v1/catalog/exchanges/{code}' },
  listFxRates: { method: 'GET', path: '/api/v1/catalog/fx-rates' },
  upsertFxRates: { method: 'POST', path: '/api/v1/catalog/fx-rates' },
  listImportMatches: { method: 'GET', path: '/api/v1/catalog/import-matches' },
  assignImportMatches: { method: 'POST', path: '/api/v1/catalog/import-matches' },
  listIndustries: { method: 'GET', path: '/api/v1/catalog/industries' },
  createIndustry: { method: 'POST', path: '/api/v1/catalog/industries' },
  deleteIndustry: { method: 'DELETE', path: '/api/v1/catalog/industries/{code}' },
  getIndustry: { method: 'GET', path: '/api/v1/catalog/industries/{code}' },
  replaceIndustry: { method: 'PUT', path: '/api/v1/catalog/industries/{code}' },
  listInstrumentProfiles: { method: 'GET', path: '/api/v1/catalog/instruments' },
  createInstrumentProfile: { method: 'POST', path: '/api/v1/catalog/instruments' },
  deleteInstrument: { method: 'DELETE', path: '/api/v1/catalog/instruments/{id}' },
  getInstrumentProfile: { method: 'GET', path: '/api/v1/catalog/instruments/{id}' },
  replaceInstrumentProfile: { method: 'PUT', path: '/api/v1/catalog/instruments/{id}' },
  createIdentifierMapping: { method: 'POST', path: '/api/v1/catalog/instruments/{id}/identifier-mappings' },
  resetPreferredPriceFeed: { method: 'DELETE', path: '/api/v1/catalog/instruments/{id}/preferred-price-feed' },
  setPreferredPriceFeed: { method: 'PUT', path: '/api/v1/catalog/instruments/{id}/preferred-price-feed' },
  listInstrumentPriceFeeds: { method: 'GET', path: '/api/v1/catalog/instruments/{id}/price-feeds' },
  getInstrumentSyncStatus: { method: 'GET', path: '/api/v1/catalog/instruments/{id}/sync-runs' },
  createInstrumentSyncRun: { method: 'POST', path: '/api/v1/catalog/instruments/{id}/sync-runs' },
  listValuations: { method: 'GET', path: '/api/v1/catalog/instruments/{id}/valuations' },
  upsertValuation: { method: 'POST', path: '/api/v1/catalog/instruments/{id}/valuations' },
  listOrganizations: { method: 'GET', path: '/api/v1/catalog/organizations' },
  createOrganization: { method: 'POST', path: '/api/v1/catalog/organizations' },
  deleteOrganization: { method: 'DELETE', path: '/api/v1/catalog/organizations/{id}' },
  getOrganization: { method: 'GET', path: '/api/v1/catalog/organizations/{id}' },
  replaceOrganization: { method: 'PUT', path: '/api/v1/catalog/organizations/{id}' },
  listPendingIdentifiers: { method: 'GET', path: '/api/v1/catalog/pending-identifiers' },
  listProviders: { method: 'GET', path: '/api/v1/catalog/providers' },
  createDataProvider: { method: 'POST', path: '/api/v1/catalog/providers' },
  deleteDataProvider: { method: 'DELETE', path: '/api/v1/catalog/providers/{code}' },
  getDataProvider: { method: 'GET', path: '/api/v1/catalog/providers/{code}' },
  replaceDataProvider: { method: 'PUT', path: '/api/v1/catalog/providers/{code}' },
  getReferenceData: { method: 'GET', path: '/api/v1/catalog/references' },
  listSectors: { method: 'GET', path: '/api/v1/catalog/sectors' },
  createSector: { method: 'POST', path: '/api/v1/catalog/sectors' },
  deleteSector: { method: 'DELETE', path: '/api/v1/catalog/sectors/{code}' },
  getSector: { method: 'GET', path: '/api/v1/catalog/sectors/{code}' },
  replaceSector: { method: 'PUT', path: '/api/v1/catalog/sectors/{code}' },
  listInstruments: { method: 'GET', path: '/api/v1/instruments' },
  lookupInstruments: { method: 'POST', path: '/api/v1/instruments/lookup' },
  getInstrument: { method: 'GET', path: '/api/v1/instruments/{instrumentId}' },
  listFundamentals: { method: 'GET', path: '/api/v1/instruments/{instrumentId}/fundamentals' },
  upsertFundamentals: { method: 'POST', path: '/api/v1/instruments/{instrumentId}/fundamentals' },
  listReportRevisions: { method: 'GET', path: '/api/v1/instruments/{instrumentId}/fundamentals/history' },
  previewReportImport: { method: 'POST', path: '/api/v1/instruments/{instrumentId}/fundamentals/import-previews' },
  createReportImport: { method: 'POST', path: '/api/v1/instruments/{instrumentId}/fundamentals/imports' },
  listPrices: { method: 'GET', path: '/api/v1/instruments/{instrumentId}/prices' },
  upsertPrices: { method: 'POST', path: '/api/v1/instruments/{instrumentId}/prices' },
  listPortfolios: { method: 'GET', path: '/api/v1/portfolios' },
  createPortfolio: { method: 'POST', path: '/api/v1/portfolios' },
  deletePortfolio: { method: 'DELETE', path: '/api/v1/portfolios/{portfolioId}' },
  getPortfolio: { method: 'GET', path: '/api/v1/portfolios/{portfolioId}' },
  renamePortfolio: { method: 'PUT', path: '/api/v1/portfolios/{portfolioId}' },
  listPortfolioSplits: { method: 'GET', path: '/api/v1/portfolios/{portfolioId}/corporate-actions' },
  bookSplit: { method: 'PUT', path: '/api/v1/portfolios/{portfolioId}/corporate-actions/{actionId}/booking' },
  createForeignTransaction: { method: 'POST', path: '/api/v1/portfolios/{portfolioId}/foreign-transactions' },
  getPortfolioHistory: { method: 'GET', path: '/api/v1/portfolios/{portfolioId}/history' },
  previewImport: { method: 'POST', path: '/api/v1/portfolios/{portfolioId}/import-previews' },
  listImports: { method: 'GET', path: '/api/v1/portfolios/{portfolioId}/imports' },
  createImport: { method: 'POST', path: '/api/v1/portfolios/{portfolioId}/imports' },
  getImport: { method: 'GET', path: '/api/v1/portfolios/{portfolioId}/imports/{id}' },
  retryImport: { method: 'POST', path: '/api/v1/portfolios/{portfolioId}/imports/{id}/attempts' },
  listPendingImports: { method: 'GET', path: '/api/v1/portfolios/{portfolioId}/pending-imports' },
  listAnnualReports: { method: 'GET', path: '/api/v1/portfolios/{portfolioId}/reports' },
  getAnnualReport: { method: 'GET', path: '/api/v1/portfolios/{portfolioId}/reports/{year}' },
  compareStocks: { method: 'GET', path: '/api/v1/portfolios/{portfolioId}/stock-comparison' },
  getPortfolioSummary: { method: 'GET', path: '/api/v1/portfolios/{portfolioId}/summary' },
  listTransactions: { method: 'GET', path: '/api/v1/portfolios/{portfolioId}/transactions' },
  createTransaction: { method: 'POST', path: '/api/v1/portfolios/{portfolioId}/transactions' },
  getLedgerOverview: { method: 'GET', path: '/api/v1/portfolios/{portfolioId}/transactions/overview' },
  getTransaction: { method: 'GET', path: '/api/v1/portfolios/{portfolioId}/transactions/{transactionId}' },
  cancelTransaction: { method: 'POST', path: '/api/v1/portfolios/{portfolioId}/transactions/{transactionId}/cancellations' },
  createUpload: { method: 'POST', path: '/api/v1/portfolios/{portfolioId}/uploads' },
  getWatchlist: { method: 'GET', path: '/api/v1/portfolios/{portfolioId}/watchlist' },
  deleteWatchlistItem: { method: 'DELETE', path: '/api/v1/portfolios/{portfolioId}/watchlist/{instrumentId}' },
  addWatchlistItem: { method: 'PUT', path: '/api/v1/portfolios/{portfolioId}/watchlist/{instrumentId}' },
  createRegistration: { method: 'POST', path: '/api/v1/registrations' },
  createSession: { method: 'POST', path: '/api/v1/sessions' },
  deleteSession: { method: 'DELETE', path: '/api/v1/sessions/current' },
  getSession: { method: 'GET', path: '/api/v1/sessions/current' },
  listUsers: { method: 'GET', path: '/api/v1/users' },
  createUser: { method: 'POST', path: '/api/v1/users' },
  getCurrentUser: { method: 'GET', path: '/api/v1/users/me' },
  listAccessTokens: { method: 'GET', path: '/api/v1/users/me/access-tokens' },
  createAccessToken: { method: 'POST', path: '/api/v1/users/me/access-tokens' },
  revokeAccessToken: { method: 'DELETE', path: '/api/v1/users/me/access-tokens/{tokenId}' },
  getAccessToken: { method: 'GET', path: '/api/v1/users/me/access-tokens/{tokenId}' },
  listNotifications: { method: 'GET', path: '/api/v1/users/me/notifications' },
  markAllNotificationsRead: { method: 'PUT', path: '/api/v1/users/me/notifications/read' },
  getUnreadNotificationCount: { method: 'GET', path: '/api/v1/users/me/notifications/unread-count' },
  deleteNotification: { method: 'DELETE', path: '/api/v1/users/me/notifications/{notificationId}' },
  setNotificationRead: { method: 'PUT', path: '/api/v1/users/me/notifications/{notificationId}/read' },
  changePassword: { method: 'PUT', path: '/api/v1/users/me/password' },
  getPortfolioPreferences: { method: 'GET', path: '/api/v1/users/me/portfolio' },
  selectPortfolio: { method: 'PUT', path: '/api/v1/users/me/portfolio' },
  listPriceAlerts: { method: 'GET', path: '/api/v1/users/me/price-alerts' },
  createPriceAlert: { method: 'POST', path: '/api/v1/users/me/price-alerts' },
  listPriceAlertQuotes: { method: 'GET', path: '/api/v1/users/me/price-alerts/quotes' },
  deletePriceAlert: { method: 'DELETE', path: '/api/v1/users/me/price-alerts/{alertId}' },
  replacePriceAlert: { method: 'PUT', path: '/api/v1/users/me/price-alerts/{alertId}' },
  deleteUser: { method: 'DELETE', path: '/api/v1/users/{userId}' },
  getUser: { method: 'GET', path: '/api/v1/users/{userId}' },
  replaceUser: { method: 'PUT', path: '/api/v1/users/{userId}' },
  sendNotification: { method: 'POST', path: '/api/v1/users/{userId}/notifications' },
} as const

export interface ApiRequests {
  getMarketDataOverview: { path?: never; query?: never; body?: never }
  getRemoteCatalog: { path?: never; query?: never; body?: never }
  pullMarketSelection: { path?: never; query?: never; body: MarketDataSelection }
  changeMarketSubscription: { path?: never; query?: never; body: SubscriptionChange }
  saveMarketSubscription: { path?: never; query?: never; body: MarketDataSelection }
  setEodhdSchedule: { path?: never; query?: never; body: EodhdSchedule }
  createRemoteInstrument: { path?: never; query?: never; body: NewSecurity }
  deleteRemoteInstrument: { path: { id: number }; query?: { includeFeeds?: boolean }; body?: never }
  getRemoteInstrument: { path: { id: number }; query?: never; body?: never }
  updateRemoteInstrument: { path: { id: number }; query?: never; body: NewSecurity }
  listRemoteListings: { path: { id: number }; query?: never; body?: never }
  listRemoteJobs: { path?: never; query?: never; body?: never }
  startRemoteJob: { path?: never; query?: never; body: ProviderRequest }
  createRemoteListing: { path?: never; query?: never; body: NewListing }
  deleteRemoteListing: { path: { id: number }; query?: never; body?: never }
  deleteRemoteFeed: { path: { id: number; symbol: string }; query?: never; body?: never }
  saveRemoteFeed: { path: { id: number; symbol: string }; query?: never; body: FeedInterval }
  listRemoteOrganizations: { path?: never; query?: never; body?: never }
  createRemoteOrganization: { path?: never; query?: never; body: NewOrganization }
  deleteRemoteOrganization: { path: { id: number }; query?: never; body?: never }
  updateRemoteOrganization: { path: { id: number }; query?: never; body: NewOrganization }
  getMarketDataPull: { path?: never; query?: never; body?: never }
  pullMarketData: { path?: never; query?: { full?: boolean }; body?: never }
  listMarketDataRuns: { path?: never; query?: { limit?: number }; body?: never }
  createMarketDataRun: { path?: never; query?: never; body: BatchRequest }
  getMarketDataRun: { path: { runId: UUID }; query?: never; body?: never }
  getMarketDataStatus: { path?: never; query?: never; body?: never }
  getOperationalMetrics: { path?: never; query?: never; body?: never }
  listCorporateActions: { path?: never; query?: { instrumentId?: string }; body?: never }
  createCorporateAction: { path?: never; query?: never; body: ActionInput }
  deleteCorporateAction: { path: { id: UUID }; query?: never; body?: never }
  listCountries: { path?: never; query?: never; body?: never }
  createCountry: { path?: never; query?: never; body: Country }
  deleteCountry: { path: { code: string }; query?: never; body?: never }
  getCountry: { path: { code: string }; query?: never; body?: never }
  replaceCountry: { path: { code: string }; query?: never; body: Country }
  listCurrencies: { path?: never; query?: never; body?: never }
  createCurrency: { path?: never; query?: never; body: Currency }
  deleteCurrency: { path: { code: string }; query?: never; body?: never }
  getCurrency: { path: { code: string }; query?: never; body?: never }
  replaceCurrency: { path: { code: string }; query?: never; body: Currency }
  exportCatalog: { path: { format: "csv" | "zip" }; query?: never; body: Selection }
  importCatalog: { path: { format: "csv" | "zip" }; query?: { preview?: boolean }; body: Blob }
  getCatalogTemplates: { path?: never; query?: never; body?: never }
  listExchanges: { path?: never; query?: never; body?: never }
  createExchange: { path?: never; query?: never; body: Exchange }
  deleteExchange: { path: { code: string }; query?: never; body?: never }
  getExchange: { path: { code: string }; query?: never; body?: never }
  replaceExchange: { path: { code: string }; query?: never; body: Exchange }
  listFxRates: { path?: never; query?: { baseCurrency?: string; quoteCurrency?: string; to?: string }; body?: never }
  upsertFxRates: { path?: never; query?: never; body: RatesInput }
  listImportMatches: { path?: never; query?: never; body?: never }
  assignImportMatches: { path?: never; query?: never; body: Array<ImportMatch> }
  listIndustries: { path?: never; query?: never; body?: never }
  createIndustry: { path?: never; query?: never; body: Industry }
  deleteIndustry: { path: { code: string }; query?: never; body?: never }
  getIndustry: { path: { code: string }; query?: never; body?: never }
  replaceIndustry: { path: { code: string }; query?: never; body: Industry }
  listInstrumentProfiles: { path?: never; query?: { limit?: number; offset?: number; q?: string }; body?: never }
  createInstrumentProfile: { path?: never; query?: never; body: Profile }
  deleteInstrument: { path: { id: string }; query?: never; body?: never }
  getInstrumentProfile: { path: { id: string }; query?: never; body?: never }
  replaceInstrumentProfile: { path: { id: string }; query?: never; body: Profile }
  createIdentifierMapping: { path: { id: string }; query?: never; body: Identifier }
  resetPreferredPriceFeed: { path: { id: string }; query?: never; body?: never }
  setPreferredPriceFeed: { path: { id: string }; query?: never; body: PriceFeedPreference }
  listInstrumentPriceFeeds: { path: { id: string }; query?: never; body?: never }
  getInstrumentSyncStatus: { path: { id: string }; query?: never; body?: never }
  createInstrumentSyncRun: { path: { id: string }; query?: never; body?: Request }
  listValuations: { path: { id: string }; query?: never; body?: never }
  upsertValuation: { path: { id: string }; query?: never; body: CatalogValuation }
  listOrganizations: { path?: never; query?: never; body?: never }
  createOrganization: { path?: never; query?: never; body: OrganizationInput }
  deleteOrganization: { path: { id: UUID }; query?: never; body?: never }
  getOrganization: { path: { id: UUID }; query?: never; body?: never }
  replaceOrganization: { path: { id: UUID }; query?: never; body: OrganizationInput }
  listPendingIdentifiers: { path?: never; query?: never; body?: never }
  listProviders: { path?: never; query?: never; body?: never }
  createDataProvider: { path?: never; query?: never; body: DataProvider }
  deleteDataProvider: { path: { code: string }; query?: never; body?: never }
  getDataProvider: { path: { code: string }; query?: never; body?: never }
  replaceDataProvider: { path: { code: string }; query?: never; body: DataProvider }
  getReferenceData: { path?: never; query?: never; body?: never }
  listSectors: { path?: never; query?: never; body?: never }
  createSector: { path?: never; query?: never; body: Sector }
  deleteSector: { path: { code: string }; query?: never; body?: never }
  getSector: { path: { code: string }; query?: never; body?: never }
  replaceSector: { path: { code: string }; query?: never; body: Sector }
  listInstruments: { path?: never; query?: { limit?: number; offset?: number; q?: string }; body?: never }
  lookupInstruments: { path?: never; query?: never; body: Array<string> }
  getInstrument: { path: { instrumentId: string }; query?: never; body?: never }
  listFundamentals: { path: { instrumentId: string }; query?: { currency?: string; from?: string; limit?: number; offset?: number; source?: string; to?: string }; body?: never }
  upsertFundamentals: { path: { instrumentId: string }; query?: never; body: FundamentalsBatchInput }
  listReportRevisions: { path: { instrumentId: string }; query: { currency: string; period: FiscalPeriod; source: string; year: number }; body?: never }
  previewReportImport: { path: { instrumentId: string }; query?: never; body: ImportRequest }
  createReportImport: { path: { instrumentId: string }; query?: never; body: ImportSelection }
  listPrices: { path: { instrumentId: string }; query?: { currency?: string; from?: string; limit?: number; offset?: number; preferred?: boolean; source?: string; to?: string }; body?: never }
  upsertPrices: { path: { instrumentId: string }; query?: never; body: PriceBatchInput }
  listPortfolios: { path?: never; query?: never; body?: never }
  createPortfolio: { path?: never; query?: never; body: PortfolioInput }
  deletePortfolio: { path: { portfolioId: string }; query?: never; body?: never }
  getPortfolio: { path: { portfolioId: string }; query?: never; body?: never }
  renamePortfolio: { path: { portfolioId: string }; query?: never; body: PortfolioName }
  listPortfolioSplits: { path: { portfolioId: string }; query?: never; body?: never }
  bookSplit: { path: { actionId: UUID; portfolioId: string }; query?: never; body: ApplySplit }
  createForeignTransaction: { path: { portfolioId: string }; query?: never; body: ForeignBooking }
  getPortfolioHistory: { path: { portfolioId: string }; query: { from: string; to: string }; body?: never }
  previewImport: { path: { portfolioId: string }; query?: never; body: ImportInput }
  listImports: { path: { portfolioId: string }; query?: { limit?: number; offset?: number }; body?: never }
  createImport: { path: { portfolioId: string }; query?: never; body: ImportInput }
  getImport: { path: { portfolioId: string; id: UUID }; query?: never; body?: never }
  retryImport: { path: { id: UUID; portfolioId: string }; query?: { allowPartial?: boolean }; body?: never }
  listPendingImports: { path: { portfolioId: string }; query?: { isin?: string }; body?: never }
  listAnnualReports: { path: { portfolioId: string }; query?: never; body?: never }
  getAnnualReport: { path: { portfolioId: string; year: string }; query?: never; body?: never }
  compareStocks: { path: { portfolioId: string }; query: { adjusted?: boolean; from: string; source: string; to: string }; body?: never }
  getPortfolioSummary: { path: { portfolioId: string }; query?: { asOf?: string }; body?: never }
  listTransactions: { path: { portfolioId: string }; query?: { from?: string; instrumentId?: string; limit?: number; newestFirst?: boolean; offset?: number; q?: string; to?: string; type?: BookingType }; body?: never }
  createTransaction: { path: { portfolioId: string }; query?: never; body: EntryInput }
  getLedgerOverview: { path: { portfolioId: string }; query?: never; body?: never }
  getTransaction: { path: { portfolioId: string; transactionId: UUID }; query?: never; body?: never }
  cancelTransaction: { path: { portfolioId: string; transactionId: UUID }; query?: never; body?: VoidRequest }
  createUpload: { path: { portfolioId: string }; query: { filename: string }; body: Blob }
  getWatchlist: { path: { portfolioId: string }; query?: never; body?: never }
  deleteWatchlistItem: { path: { instrumentId: string; portfolioId: string }; query?: never; body?: never }
  addWatchlistItem: { path: { instrumentId: string; portfolioId: string }; query?: never; body?: never }
  createRegistration: { path?: never; query?: never; body: Credentials }
  createSession: { path?: never; query?: never; body: Credentials }
  deleteSession: { path?: never; query?: never; body?: never }
  getSession: { path?: never; query?: never; body?: never }
  listUsers: { path?: never; query?: { q?: string; role?: Role; limit?: number; offset?: number }; body?: never }
  createUser: { path?: never; query?: never; body: UserCreation }
  getCurrentUser: { path?: never; query?: never; body?: never }
  listAccessTokens: { path?: never; query?: never; body?: never }
  createAccessToken: { path?: never; query?: never; body: TokenInput }
  revokeAccessToken: { path: { tokenId: UUID }; query?: never; body?: never }
  getAccessToken: { path: { tokenId: UUID }; query?: never; body?: never }
  listNotifications: { path?: never; query?: { unreadOnly?: boolean; limit?: number; offset?: number }; body?: never }
  markAllNotificationsRead: { path?: never; query?: never; body?: never }
  getUnreadNotificationCount: { path?: never; query?: never; body?: never }
  deleteNotification: { path: { notificationId: string }; query?: never; body?: never }
  setNotificationRead: { path: { notificationId: string }; query?: never; body: NotificationReadState }
  changePassword: { path?: never; query?: never; body: PasswordChange }
  getPortfolioPreferences: { path?: never; query?: never; body?: never }
  selectPortfolio: { path?: never; query?: never; body: PortfolioSelection }
  listPriceAlerts: { path?: never; query?: never; body?: never }
  createPriceAlert: { path?: never; query?: never; body: PriceAlertInput }
  listPriceAlertQuotes: { path?: never; query: { instrumentId: string }; body?: never }
  deletePriceAlert: { path: { alertId: string }; query?: never; body?: never }
  replacePriceAlert: { path: { alertId: string }; query?: never; body: PriceAlertInput }
  deleteUser: { path: { userId: UUID }; query?: never; body?: never }
  getUser: { path: { userId: UUID }; query?: never; body?: never }
  replaceUser: { path: { userId: UUID }; query?: never; body: UserUpdate }
  sendNotification: { path: { userId: string }; query?: never; body: NotificationDraft }
}

export interface ApiResponses {
  getMarketDataOverview: Overview
  getRemoteCatalog: CatalogSelection
  pullMarketSelection: PullStatus
  changeMarketSubscription: PullStatus
  saveMarketSubscription: void
  setEodhdSchedule: void
  createRemoteInstrument: number
  deleteRemoteInstrument: void
  getRemoteInstrument: NewSecurity
  updateRemoteInstrument: void
  listRemoteListings: Array<RemoteListing>
  listRemoteJobs: Array<RemoteJob>
  startRemoteJob: number
  createRemoteListing: number
  deleteRemoteListing: void
  deleteRemoteFeed: void
  saveRemoteFeed: void
  listRemoteOrganizations: Array<RemoteOrganization>
  createRemoteOrganization: number
  deleteRemoteOrganization: void
  updateRemoteOrganization: void
  getMarketDataPull: PullStatus
  pullMarketData: PullStatus
  listMarketDataRuns: Array<SyncJobSummary>
  createMarketDataRun: BatchRun
  getMarketDataRun: BatchRun
  getMarketDataStatus: MarketDataStatus
  getOperationalMetrics: string
  listCorporateActions: Array<Action>
  createCorporateAction: Changes
  deleteCorporateAction: void
  listCountries: Array<Country>
  createCountry: Country
  deleteCountry: void
  getCountry: Country
  replaceCountry: Country
  listCurrencies: Array<Currency>
  createCurrency: Currency
  deleteCurrency: void
  getCurrency: Currency
  replaceCurrency: Currency
  exportCatalog: Blob
  importCatalog: Array<DatasetSummary>
  getCatalogTemplates: Blob
  listExchanges: Array<Exchange>
  createExchange: Exchange
  deleteExchange: void
  getExchange: Exchange
  replaceExchange: Exchange
  listFxRates: Array<Rate>
  upsertFxRates: Changes
  listImportMatches: Array<ImportMatch>
  assignImportMatches: number
  listIndustries: Array<Industry>
  createIndustry: Industry
  deleteIndustry: void
  getIndustry: Industry
  replaceIndustry: Industry
  listInstrumentProfiles: PageProfile
  createInstrumentProfile: Profile
  deleteInstrument: void
  getInstrumentProfile: Profile
  replaceInstrumentProfile: void
  createIdentifierMapping: void
  resetPreferredPriceFeed: void
  setPreferredPriceFeed: void
  listInstrumentPriceFeeds: Array<PriceFeed>
  getInstrumentSyncStatus: Status
  createInstrumentSyncRun: Run
  listValuations: Array<CatalogValuation>
  upsertValuation: void
  listOrganizations: Array<Organization>
  createOrganization: Organization
  deleteOrganization: void
  getOrganization: Organization
  replaceOrganization: Organization
  listPendingIdentifiers: Array<Identifier>
  listProviders: Array<DataProvider>
  createDataProvider: DataProvider
  deleteDataProvider: void
  getDataProvider: DataProvider
  replaceDataProvider: DataProvider
  getReferenceData: References
  listSectors: Array<Sector>
  createSector: Sector
  deleteSector: void
  getSector: Sector
  replaceSector: Sector
  listInstruments: PageInstrument
  lookupInstruments: Array<Instrument>
  getInstrument: Instrument
  listFundamentals: PageFundamentals
  upsertFundamentals: FundamentalsBatchResult
  listReportRevisions: Array<Revision>
  previewReportImport: ImportPreview
  createReportImport: FundamentalsBatchResult
  listPrices: PagePrice
  upsertPrices: PriceBatchResult
  listPortfolios: Array<Portfolio>
  createPortfolio: Portfolio
  deletePortfolio: void
  getPortfolio: Portfolio
  renamePortfolio: Portfolio
  listPortfolioSplits: Array<Split>
  bookSplit: Entry
  createForeignTransaction: Entry
  getPortfolioHistory: History
  previewImport: ImportResult
  listImports: Array<ImportBatch>
  createImport: ImportResult
  getImport: ImportBatch
  retryImport: ImportResult
  listPendingImports: Array<PendingSummary>
  listAnnualReports: Array<AnnualComparison>
  getAnnualReport: AnnualReport
  compareStocks: Array<Comparison>
  getPortfolioSummary: Summary
  listTransactions: EntryPage
  createTransaction: Entry
  getLedgerOverview: LedgerOverview
  getTransaction: Entry
  cancelTransaction: void
  createUpload: Upload
  getWatchlist: Array<string>
  deleteWatchlistItem: void
  addWatchlistItem: void
  createRegistration: User
  createSession: User
  deleteSession: void
  getSession: User
  listUsers: Array<User>
  createUser: User
  getCurrentUser: User
  listAccessTokens: Array<AccessToken>
  createAccessToken: IssuedToken
  revokeAccessToken: void
  getAccessToken: AccessToken
  listNotifications: Array<Notification>
  markAllNotificationsRead: void
  getUnreadNotificationCount: number
  deleteNotification: void
  setNotificationRead: void
  changePassword: void
  getPortfolioPreferences: PortfolioPreferences
  selectPortfolio: void
  listPriceAlerts: Array<PriceAlert>
  createPriceAlert: PriceAlert
  listPriceAlertQuotes: Array<PriceAlertQuote>
  deletePriceAlert: void
  replacePriceAlert: PriceAlert
  deleteUser: void
  getUser: User
  replaceUser: User
  sendNotification: Notification
}
