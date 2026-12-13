// Generated from Quarkus OpenAPI by npm run api:generate. Do not edit.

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
  newUnits: Decimal
  oldUnits: Decimal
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
  dividends: Decimal
  fees: Decimal
  instrumentId: string
  interest: Decimal
  openLots: Array<OpenLot>
  quantity: Decimal
  realizedProfit: Decimal
  soldProceeds: Decimal
  taxPaid: Decimal
  taxRefunded: Decimal
  totalProfit: Decimal | null
  tradeFees: Decimal
  unrealizedProfit: Decimal | null
}

export type BatchRequest = {
  instrumentIds: Array<string>
  mode: Mode
}

export type BatchRun = {
  currentId: string | null
  finishedAt: Instant | null
  instrumentIds: Array<string>
  mode: Mode
  outcomes: Array<Outcome>
  startedAt: Instant
  state: BatchState
  stopReason: string | null
  waitingUntil: Instant | null
}

export type BatchState = "RUNNING" | "FINISHED" | "STOPPED"

export type BookingType = "BUY" | "SELL" | "DIVIDEND" | "INTEREST" | "DEPOSIT" | "WITHDRAWAL" | "FEE" | "TAX" | "TAX_REFUND" | "SPLIT"

export type CatalogExchangeData = "COUNTRIES" | "CURRENCIES" | "SECTORS" | "INDUSTRIES" | "EXCHANGES" | "PROVIDERS" | "ORGANIZATIONS" | "INSTRUMENTS" | "PRICES" | "REPORTS" | "VALUATIONS" | "SPLITS" | "FX_RATES"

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

export type Credentials = {
  email: string
  password: string
}

export type CurrencyOption = {
  code: string
  name: string
  symbol: string
}

export type DatasetSummary = {
  added: number
  dataset: CatalogExchangeData
  skipped: number
  updated: number
}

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
  amount: Decimal
  currency: string
  date: LocalDate
  existingEntryId: UUID
  externalReference: string
  fee: Decimal
  instrumentId: string
  note: string
  quantity: Decimal
  timestamp: OffsetDateTime
  type: BookingType
  unitPrice: Decimal
}

export type EntryPage = {
  items: Array<Entry>
  limit: number
  offset: number
  total: number
}

export type Failure = {
  code: string
  dataset: string
  message: string
}

export type FiscalPeriod = "FY" | "Q1" | "Q2" | "Q3" | "Q4"

export type ForeignBooking = {
  booking: EntryInput
  eurPerUnit: Decimal
}

export type Fundamentals = {
  bookValuePerShare: string
  companyPublishedOn: LocalDate
  companyRevision: string
  corrected: boolean
  currency: string
  dividendPerShare: string
  dividendYield: string
  eps: string
  fiscalPeriod: FiscalPeriod
  fiscalYear: number
  freeCashFlow: string
  freeCashFlowMargin: string
  instrumentId: string
  netIncome: string
  netMargin: string
  operatingIncome: string
  operatingMargin: string
  pe: string
  periodEnd: LocalDate
  periodEndClose: string
  priceBook: string
  publishedOn: LocalDate
  revenue: string
  revenueGrowth: string
  sharePublishedOn: LocalDate
  shareRevision: string
  source: string
  totalAssets: string
  yearEndPe: string
}

export type FundamentalsBatchInput = {
  expectedRevision: number
  periods: Array<FundamentalsInput>
  scope: ReportScope
  source: string
}

export type FundamentalsBatchResult = {
  upserted: number
}

export type FundamentalsInput = {
  bookValuePerShare: Decimal
  currency: string
  dividendPerShare: Decimal
  dividendYield: Decimal
  documentRefs: string
  eps: Decimal
  fiscalPeriod: FiscalPeriod
  fiscalYear: number
  freeCashFlow: Decimal
  freeCashFlowMargin: Decimal
  netIncome: Decimal
  netMargin: Decimal
  operatingIncome: Decimal
  operatingMargin: Decimal
  pe: Decimal
  periodEnd: LocalDate
  periodStart: LocalDate
  priceBook: Decimal
  publishedOn: LocalDate
  revenue: Decimal
  revenueGrowth: Decimal
  totalAssets: Decimal
}

export type FxConversion = {
  currency: string
  eurPerUnit: Decimal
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
  isin: string | null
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

export type ImportInput = {
  filename: string
  instruments: Array<InstrumentInput>
  source: Source
  transactions: Array<EntryInput>
  uploadId: UUID
}

export type ImportPreview = {
  issuer: string
  periods: Array<FundamentalsInput>
  previewId: string
  source: string
}

export type ImportRequest = {
  cik: string
  provider: Provider
}

export type ImportResult = {
  added: number
  batchId: UUID | null
  conflictReferences: Array<string>
  conflicts: number
  duplicates: number
  pending: number
  pendingId: UUID | null
}

export type ImportSelection = {
  periods: Array<PeriodKey>
  previewId: string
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
  country: string
  currency: string
  id: string
  isin: string
  kind: InstrumentKind
  name: string
  sector: string
  symbol: string
}

export type InstrumentKind = "STOCK" | "ETF" | "BOND_ETF" | "FUND" | "ETC" | "CRYPTO"

export type InstrumentStatus = {
  availableModes: Array<Mode>
  instrument: MarketData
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

export type Mode = "PRICES" | "SEC_REPORTS" | "EODHD_REPORTS"

export type Month = {
  month: number
  totals: Totals
}

export type OffsetDateTime = string

export type OpenLot = {
  date: LocalDate
  quantity: Decimal
  returnPct: Decimal | null
  unitCost: Decimal
  unrealizedProfit: Decimal | null
}

export type Organization = {
  country: string
  description: string
  id: UUID
  industry: string
  name: string
  secCik: string | null
}

export type Outcome = {
  instrumentId: string
  message: string | null
  saved: number
  state: ItemState
}

export type Overview = {
  eodhd: Snapshot
  eodhdConfigured: boolean
  instruments: Array<InstrumentStatus>
  latest: BatchRun | null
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

export type PendingSummary = {
  filename: string
  id: UUID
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
  close: string
  currency: string
  date: LocalDate
  high: string | null
  instrumentId: string
  low: string | null
  open: string | null
  recordedAt: Instant
  source: string
  volume: string | null
}

export type PriceBatchInput = {
  currency: string
  prices: Array<PriceInput>
  source: string
}

export type PriceBatchResult = {
  upserted: number
}

export type PriceInput = {
  adjustedClose: Decimal
  close: Decimal
  date: LocalDate
  high: Decimal
  low: Decimal
  open: Decimal
  recordedAt: OffsetDateTime
  volume: Decimal
}

export type Profile = {
  benchmark: string
  companyDescription: string
  description: string
  distribution: string
  expenseRatio: Decimal | null
  industry: string
  instrument: InstrumentInput
  issuer: string
  issuerCountry: string
  issuerId: UUID | null
  providerSymbol: string
  quoteCurrency: string
  replication: string
  secCik: string | null
  syncEnabled: boolean
  syncFundamentals: boolean
}

export type Provider = "SEC" | "EODHD"

export type Quote = {
  close: string
  currency: string
  date: LocalDate
  source: string
}

export type Rate = {
  currency: string
  date: LocalDate
  eurPerUnit: string
  source: string
}

export type RateInput = {
  date: LocalDate
  eurPerUnit: Decimal
}

export type RatesInput = {
  currency: string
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

export type ReportScope = "COMPANY" | "SHARE"

export type Request = {
  from: LocalDate
  fundamentals: boolean
  to: LocalDate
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
  pricesUpserted: number
  startedAt: Instant
  state: State
  to: LocalDate
}

export type Selection = {
  ids: Array<string>
  includeDependencies: boolean
  parts: Array<CatalogExchangeData>
}

export type Settlement = {
  amount: Decimal
  currency: string
  eurPerUnit: Decimal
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

export type State = "RUNNING" | "SUCCESS" | "NO_DATA" | "PARTIAL" | "FAILED"

export type Status = {
  fundamentalsEnabled: boolean
  instrumentId: string
  lastRun: Run
  quoteCurrency: string
  source: string
  symbol: string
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

export type Valuation = {
  date: LocalDate
  fx: FxConversion | null
  kind: "MARKET" | "TRADE"
  price: Decimal
  source: string
  splitAdjusted: boolean
}

export type VoidRequest = {
  reason: string
}

export type Warning = {
  code: string
  date: LocalDate
  instrumentId: string | null
  quantity: Decimal | null
  transactionId: UUID | null
}

export type Decimal = string

export interface ApiQueries {
  "POST /api/v1/catalog/exchange/import/{format}": {
    "preview"?: boolean
  }
  "GET /api/v1/catalog/fx-rates": {
    "currency"?: string
    "to"?: string
  }
  "GET /api/v1/instruments": {
    "limit"?: number
    "offset"?: number
    "q"?: string
  }
  "GET /api/v1/instruments/{instrumentId}/fundamentals": {
    "currency"?: string
    "from"?: string
    "limit"?: number
    "offset"?: number
    "source"?: string
    "to"?: string
  }
  "GET /api/v1/instruments/{instrumentId}/fundamentals/history": {
    "currency"?: string
    "period"?: FiscalPeriod
    "source"?: string
    "year"?: number
  }
  "GET /api/v1/instruments/{instrumentId}/prices": {
    "currency"?: string
    "from"?: string
    "limit"?: number
    "offset"?: number
    "preferred"?: boolean
    "source"?: string
    "to"?: string
  }
  "GET /api/v1/portfolios/{portfolioId}/history": {
    "from"?: string
    "to"?: string
  }
  "GET /api/v1/portfolios/{portfolioId}/imports": {
    "limit"?: number
    "offset"?: number
  }
  "POST /api/v1/portfolios/{portfolioId}/imports/upload": {
    "filename"?: string
  }
  "GET /api/v1/portfolios/{portfolioId}/stock-comparison": {
    "adjusted"?: boolean
    "from"?: string
    "source"?: string
    "to"?: string
  }
  "GET /api/v1/portfolios/{portfolioId}/summary": {
    "asOf"?: string
  }
  "GET /api/v1/portfolios/{portfolioId}/transactions": {
    "from"?: string
    "instrumentId"?: string
    "limit"?: number
    "newestFirst"?: boolean
    "offset"?: number
    "q"?: string
    "to"?: string
    "type"?: string
  }
}
