export type TransactionType =
  | 'buy'
  | 'sell'
  | 'dividend'
  | 'interest'
  | 'deposit'
  | 'withdrawal'
  | 'fee'
  | 'tax'
  | 'taxRefund'
  | 'split'

export interface BookingDecimals {
  amount: string
  fee: string
  quantity?: string
  unitPrice?: string
}

export interface Transaction {
  id: string
  date: string
  timestamp?: string
  type: TransactionType
  assetId?: string
  quantity?: number
  price?: number
  amount: number
  fee: number
  note?: string
  source: 'Manuell' | 'CSV'
  reference?: string
  exactAmounts?: BookingDecimals
  ledgerId?: string
  corporateActionId?: string
  settlement?: { currency: string; exchangeRate: string; amount: string; fee: string; unitPrice?: string | null }
}

export type TransactionDraft = Omit<Transaction, 'id' | 'ledgerId' | 'settlement' | 'corporateActionId'> & {
  foreign?: { currency: string; exchangeRate: string }
}

export interface Asset {
  id: string
  name: string
  symbol: string
  isin: string
  category: 'Aktie' | 'ETF' | 'Anleihen-ETF' | 'Fonds' | 'ETC' | 'Krypto'
  sector: string
  country: string
  currency: string
  price: number
  priceDate?: string
  priceCurrency?: string
  valuationKind?: 'MARKET' | 'TRADE'
  valuationSource?: string
  valuationFx?: { currency: string; originalPrice: string; exchangeRate: string; rateDate: string; source: string }
  dailyChangePct: number | null
  color: string
  initials: string
  description: string
  pe?: number
  dividendYield?: number
}

export interface Position {
  asset: Asset
  quantity: number
  averageCost: number | null
  cost: number | null
  value: number | null
  profit: number | null
  returnPct: number | null
  weight: number | null
  basisComplete?: boolean
}

export interface PricePoint {
  splitFactor?: number
  date: string
  source?: string
  recordedAt?: string
  hasOhlc?: boolean
  hasVolume?: boolean
  open: number
  high: number
  low: number
  close: number
  volume: number
}

export const chartColors = ['#7155f4', '#3cb7c0', '#f0a948', '#a88af5', '#4b85ed', '#de7ea8', '#65748f', '#b9c3d8']

export const transactionLabels: Record<TransactionType, string> = {
  buy: 'Kauf',
  sell: 'Verkauf',
  dividend: 'Dividende',
  interest: 'Zinsen',
  deposit: 'Einzahlung',
  withdrawal: 'Auszahlung',
  fee: 'Gebühr',
  tax: 'Steuer',
  taxRefund: 'Steuererstattung',
  split: 'Aktiensplit',
}

export function compareTransactions(
  a: Pick<Transaction, 'date' | 'timestamp' | 'corporateActionId'>,
  b: Pick<Transaction, 'date' | 'timestamp' | 'corporateActionId'>,
) {
  const day = a.date.localeCompare(b.date)
  if (day) return day
  if (!!a.corporateActionId !== !!b.corporateActionId) return a.corporateActionId ? -1 : 1
  if (a.timestamp === b.timestamp) return 0

  const left = a.timestamp ? Date.parse(a.timestamp) : Number.NaN
  const right = b.timestamp ? Date.parse(b.timestamp) : Number.NaN
  if (!Number.isFinite(left)) return Number.isFinite(right) ? 1 : 0
  if (!Number.isFinite(right)) return -1
  if (left !== right) return left - right

  const fractionalSeconds = (timestamp: string | undefined) =>
    timestamp?.match(/\.(\d+)(?:Z|[+-]\d{2}:?\d{2})$/i)?.[1]?.padEnd(9, '0') ?? '000000000'
  return fractionalSeconds(a.timestamp).localeCompare(fractionalSeconds(b.timestamp))
}

export function cashMovement(row: Pick<Transaction, 'type' | 'amount' | 'fee'>) {
  const debit = ['buy', 'withdrawal', 'tax', 'fee'].includes(row.type)
  return (debit ? -row.amount : row.amount) - row.fee
}
