export type TransactionType = 'buy' | 'sell' | 'dividend' | 'interest' | 'deposit' | 'withdrawal' | 'fee' | 'tax' | 'taxRefund' | 'split'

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
  source: 'Demo' | 'Manuell' | 'CSV'
  reference?: string
  exactAmounts?: BookingDecimals
  ledgerId?: string
  corporateActionId?: string
  settlement?: { currency: string; eurPerUnit: string; amount: string; fee: string; unitPrice?: string | null }
}

export type TransactionDraft = Omit<Transaction, 'id' | 'ledgerId' | 'settlement' | 'corporateActionId'> & { foreign?: { currency: string; eurPerUnit: string } }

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
  priceSource?: 'trade'
  valuationKind?: 'MARKET' | 'TRADE'
  valuationSource?: string
  valuationFx?: { currency: string; originalPrice: string; eurPerUnit: string; rateDate: string; source: string }
  change: number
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

export interface HistoryPoint {
  date: string
  value: number
  invested: number
  benchmark: number
  returnPct: number
  benchmarkPct: number
  drawdownPct: number
  inflationPct: number
}

export interface PricePoint {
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

export const demoStart = '2025-01-02'
export const demoDate = '2026-11-30'
export const chartColors = ['#7155f4', '#3cb7c0', '#f0a948', '#a88af5', '#4b85ed', '#de7ea8', '#65748f', '#b9c3d8']

export const transactionLabels: Record<TransactionType, string> = {
  buy: 'Kauf', sell: 'Verkauf', dividend: 'Dividende', interest: 'Zinsen', deposit: 'Einzahlung',
  withdrawal: 'Auszahlung', fee: 'Gebühr', tax: 'Steuer', taxRefund: 'Steuererstattung', split: 'Aktiensplit',
}

export function compareTransactions(a: Pick<Transaction, 'date' | 'timestamp' | 'corporateActionId'>, b: Pick<Transaction, 'date' | 'timestamp' | 'corporateActionId'>) {
  const day = a.date.localeCompare(b.date)
  if (day) return day
  if (!!a.corporateActionId !== !!b.corporateActionId) return a.corporateActionId ? -1 : 1
  if (a.timestamp === b.timestamp) return 0

  const left = a.timestamp ? Date.parse(a.timestamp) : Number.NaN
  const right = b.timestamp ? Date.parse(b.timestamp) : Number.NaN
  if (!Number.isFinite(left)) return Number.isFinite(right) ? 1 : 0
  if (!Number.isFinite(right)) return -1
  if (left !== right) return left - right

  const fractionalSeconds = (timestamp: string | undefined) => timestamp?.match(/\.(\d+)(?:Z|[+-]\d{2}:?\d{2})$/i)?.[1]?.padEnd(9, '0') ?? '000000000'
  return fractionalSeconds(a.timestamp).localeCompare(fractionalSeconds(b.timestamp))
}

export function summarizeTransactionIncome(transactions: readonly Transaction[]) {
  let dividends = 0
  let interest = 0
  let taxPaid = 0
  let taxRefunds = 0
  let fees = 0
  for (const transaction of transactions) {
    if (transaction.type === 'split') continue
    fees += transaction.fee
    switch (transaction.type) {
      case 'dividend': dividends += transaction.amount; break
      case 'interest': interest += transaction.amount; break
      case 'tax': taxPaid += transaction.amount; break
      case 'taxRefund': taxRefunds += transaction.amount; break
      case 'fee': fees += transaction.amount
    }
  }
  return { dividends, interest, taxPaid, taxRefunds, taxes: taxPaid - taxRefunds, fees }
}

export const demoAssets: Asset[] = [
  { id: 'vwce', name: 'Vanguard FTSE All-World', symbol: 'VWCE', isin: 'IE00BK5BQT80', category: 'ETF', sector: 'Breit gestreut', country: 'Global', currency: 'EUR', price: 142.36, change: 0.62, color: '#7656e6', initials: 'V', description: 'Breit gestreuter Aktien-ETF auf Unternehmen aus Industrie- und Schwellenländern.' },
  { id: 'aapl', name: 'Apple', symbol: 'AAPL', isin: 'US0378331005', category: 'Aktie', sector: 'Technologie', country: 'USA', currency: 'USD', price: 229.72, change: -0.84, color: '#3e4659', initials: 'A', description: 'Entwickelt Geräte, Betriebssysteme und digitale Dienste für Privat- und Geschäftskunden.', pe: 31.4, dividendYield: 0.44 },
  { id: 'msft', name: 'Microsoft', symbol: 'MSFT', isin: 'US5949181045', category: 'Aktie', sector: 'Technologie', country: 'USA', currency: 'USD', price: 442.18, change: 1.24, color: '#357bd7', initials: 'M', description: 'Anbieter von Unternehmenssoftware, Cloud-Infrastruktur und Produktivitätswerkzeugen.', pe: 35.1, dividendYield: 0.7 },
  { id: 'nvda', name: 'NVIDIA', symbol: 'NVDA', isin: 'US67066G1040', category: 'Aktie', sector: 'Halbleiter', country: 'USA', currency: 'USD', price: 168.92, change: 2.37, color: '#1b875b', initials: 'N', description: 'Entwickelt Grafikprozessoren und Rechenplattformen für Rechenzentren, KI und Gaming.', pe: 42.8, dividendYield: 0.03 },
  { id: 'sap', name: 'SAP', symbol: 'SAP', isin: 'DE0007164600', category: 'Aktie', sector: 'Technologie', country: 'Deutschland', currency: 'EUR', price: 251.6, change: -0.32, color: '#178cc4', initials: 'S', description: 'Entwickelt Unternehmenssoftware für Finanzen, Lieferketten und Personal.', pe: 39.2, dividendYield: 0.86 },
  { id: 'asml', name: 'ASML Holding', symbol: 'ASML', isin: 'NL0010273215', category: 'Aktie', sector: 'Halbleiter', country: 'Niederlande', currency: 'EUR', price: 812.4, change: 1.53, color: '#4849bf', initials: 'A', description: 'Stellt Lithografiesysteme für die Herstellung von Halbleitern her.', pe: 33.6, dividendYield: 0.87 },
  { id: 'amzn', name: 'Amazon', symbol: 'AMZN', isin: 'US0231351067', category: 'Aktie', sector: 'Konsum', country: 'USA', currency: 'USD', price: 209.56, change: 0.78, color: '#bf681d', initials: 'A', description: 'Betreibt Onlinehandel, Logistik, Werbung und Cloud-Infrastruktur.', pe: 34.6, dividendYield: 0 },
  { id: 'googl', name: 'Alphabet', symbol: 'GOOGL', isin: 'US02079K3059', category: 'Aktie', sector: 'Kommunikation', country: 'USA', currency: 'USD', price: 208.7, change: 1.06, color: '#3175cc', initials: 'G', description: 'Betreibt Such-, Video-, Werbe- und Cloud-Dienste.', pe: 25.8, dividendYield: 0.35 },
  { id: 'vusa', name: 'Vanguard S&P 500', symbol: 'VUSA', isin: 'IE00B3XXRP09', category: 'ETF', sector: 'Breit gestreut', country: 'USA', currency: 'EUR', price: 111.36, change: 0.35, color: '#8b60bb', initials: 'V', description: 'ETF mit Ausschüttungen auf große börsennotierte Unternehmen in den USA.', dividendYield: 1.21 },
  { id: 'ibci', name: 'iShares Euro Inflation Linked', symbol: 'IBCI', isin: 'IE00B0M62X26', category: 'Anleihen-ETF', sector: 'Anleihen', country: 'Europa', currency: 'EUR', price: 235.18, change: 0.09, color: '#217d84', initials: 'I', description: 'ETF auf inflationsindexierte Staatsanleihen der Eurozone.' },
  { id: 'euna', name: 'iShares Core Global Aggregate', symbol: 'EUNA', isin: 'IE00BDBRDM35', category: 'Anleihen-ETF', sector: 'Anleihen', country: 'Global', currency: 'EUR', price: 53.76, change: 0.11, color: '#2a9ca3', initials: 'E', description: 'Global diversifizierter Anleihen-ETF mit Absicherung gegenüber dem Euro.' },
  { id: 'brkb', name: 'Berkshire Hathaway', symbol: 'BRK.B', isin: 'US0846707026', category: 'Aktie', sector: 'Finanzen', country: 'USA', currency: 'USD', price: 459.42, change: -0.17, color: '#635694', initials: 'B', description: 'Beteiligungsgesellschaft mit operativen Geschäften in Versicherungen, Energie und Transport.', pe: 17.6, dividendYield: 0 },
  { id: 'novo', name: 'Novo Nordisk', symbol: 'NOVO-B', isin: 'DK0062498333', category: 'Aktie', sector: 'Gesundheit', country: 'Dänemark', currency: 'DKK', price: 51.62, change: -1.42, color: '#286db6', initials: 'N', description: 'Pharmaunternehmen mit Schwerpunkt auf Diabetes und Adipositas.', pe: 18.4, dividendYield: 2.1 },
  { id: 'tsla', name: 'Tesla', symbol: 'TSLA', isin: 'US88160R1014', category: 'Aktie', sector: 'Konsum', country: 'USA', currency: 'USD', price: 316.12, change: 1.86, color: '#bf4d67', initials: 'T', description: 'Produziert Elektrofahrzeuge, Energiespeicher und Systeme zur Energieerzeugung.', pe: 106.3, dividendYield: 0 },
]

function demoTrade(date: string, assetId: string, quantity: number, price: number, type: 'buy' | 'sell' = 'buy'): TransactionDraft {
  return { date, type, assetId, quantity, price, amount: quantity * price, fee: 1, source: 'Demo' }
}

export const demoTransactions: Transaction[] = ([
  { date: '2025-01-02', type: 'deposit', amount: 90000, fee: 0, note: 'Startkapital', source: 'Demo' },
  demoTrade('2025-01-03', 'vwce', 300, 103.82),
  demoTrade('2025-01-06', 'aapl', 45, 196.7),
  demoTrade('2025-01-08', 'msft', 28, 361.04),
  demoTrade('2025-01-13', 'nvda', 100, 109.14),
  demoTrade('2025-02-04', 'sap', 36, 209.66),
  demoTrade('2025-02-24', 'euna', 160, 49.8),
  { date: '2025-05-15', type: 'deposit', amount: 18000, fee: 0, note: 'Depotaufstockung', source: 'Demo' },
  demoTrade('2025-05-19', 'vwce', 100, 106.36),
  demoTrade('2025-06-05', 'asml', 11, 638.2),
  { date: '2025-09-11', type: 'dividend', amount: 70.53, fee: 0, assetId: 'msft', source: 'Demo' },
  { date: '2025-11-13', type: 'dividend', amount: 44.6, fee: 0, assetId: 'aapl', source: 'Demo' },
  { date: '2026-03-16', type: 'deposit', amount: 10000, fee: 0, note: 'Depotaufstockung', source: 'Demo' },
  demoTrade('2026-03-18', 'vwce', 60, 117.26),
  demoTrade('2026-04-14', 'euna', 60, 52.13),
  { date: '2026-05-18', type: 'dividend', amount: 94.32, fee: 0, assetId: 'sap', source: 'Demo' },
  demoTrade('2026-07-14', 'nvda', 15, 151.47, 'sell'),
  { date: '2026-09-10', type: 'dividend', amount: 78.26, fee: 0, assetId: 'msft', source: 'Demo' },
  { date: '2026-11-13', type: 'dividend', amount: 48.21, fee: 0, assetId: 'aapl', source: 'Demo' },
  demoTrade('2026-11-19', 'vwce', 10, 138.92),
  { date: '2026-11-24', type: 'dividend', amount: 59.4, fee: 0, assetId: 'asml', source: 'Demo' },
  { date: '2026-11-25', type: 'tax', amount: 14.85, fee: 0, assetId: 'asml', note: 'Quellensteuer', source: 'Demo' },
] satisfies TransactionDraft[]).map((transaction, index) => ({ ...transaction, id: `demo-${index + 1}` }))

demoTransactions.push(
  { ...demoTrade('2025-11-17', 'tsla', 12, 348.5), id: 'demo-v2-tsla-buy' },
  { ...demoTrade('2026-08-03', 'tsla', 12, 318.3, 'sell'), id: 'demo-v2-tsla-sell' },
  { ...demoTrade('2026-09-07', 'novo', 32, 69.5), id: 'demo-v2-novo-buy' },
  { id: 'demo-v2-aapl-tax', date: '2025-11-13', type: 'tax', assetId: 'aapl', amount: 6.69, fee: 0, note: 'Quellensteuer', source: 'Demo' },
  { id: 'demo-v2-sap-tax', date: '2026-05-18', type: 'tax', assetId: 'sap', amount: 23.58, fee: 0, note: 'Kapitalertragsteuer', source: 'Demo' },
  { id: 'demo-v2-sap-soli', date: '2026-05-18', type: 'tax', assetId: 'sap', amount: 1.30, fee: 0, note: 'Solidaritätszuschlag', source: 'Demo' },
  { id: 'demo-v2-nvda-tax', date: '2026-07-14', type: 'tax', assetId: 'nvda', amount: 158.49, fee: 0, note: 'Kapitalertragsteuer', source: 'Demo' },
  { id: 'demo-v2-nvda-soli', date: '2026-07-14', type: 'tax', assetId: 'nvda', amount: 8.72, fee: 0, note: 'Solidaritätszuschlag', source: 'Demo' },
)

const dayMs = 86_400_000
export const demoDays = Math.round((Date.parse(demoDate) - Date.parse(demoStart)) / dayMs)

export function dateFromOffset(offset: number) {
  return new Date(Date.parse(demoStart) + offset * dayMs).toISOString().slice(0, 10)
}

export function dateOffset(date: string) {
  return Math.round((Date.parse(date) - Date.parse(demoStart)) / dayMs)
}

const marketAnchors = [0.745, 0.758, 0.731, 0.77, 0.815, 0.799, 0.841, 0.827, 0.877, 0.867, 0.927, 0.897, 0.938, 0.952, 0.935, 0.975, 0.961, 1]

function marketFactor(index: number) {
  const progress = Math.max(0, Math.min(1, index / demoDays))
  const bucket = progress * (marketAnchors.length - 1)
  const position = Math.floor(bucket)
  const weight = bucket - position
  const first = marketAnchors[position] ?? 1
  const second = marketAnchors[position + 1] ?? first
  const ripple = (Math.sin(index * 0.31) * 0.009 + Math.sin(index * 1.53) * 0.0035) * Math.sin(progress * Math.PI)
  return first + (second - first) * weight + ripple
}

const priceHistories = new Map<string, PricePoint[]>()

export function getPriceHistory(assetId: string): PricePoint[] {
  const cached = priceHistories.get(assetId)
  if (cached) return cached

  const assetIndex = demoAssets.findIndex(asset => asset.id === assetId)
  const asset = demoAssets[assetIndex]
  if (!asset) return []

  const sensitivity = asset.category === 'Anleihen-ETF' ? 0.22 : asset.id === 'nvda' ? 1.62 : 0.84 + assetIndex % 4 * 0.16
  const history: PricePoint[] = []
  for (let index = 0; index <= demoDays; index++) {
    const progress = index / demoDays
    const variation = Math.sin(index * 0.071 + assetIndex * 1.7) * Math.sin(progress * Math.PI) * 0.03 * sensitivity
    let close = asset.price * (1 + (marketFactor(index) - 1) * sensitivity + variation)
    if (index === demoDays - 1) close = asset.price / (1 + asset.change / 100)
    const open = (history.at(-1)?.close ?? close) * (1 + Math.sin(index * 1.91 + assetIndex) * 0.005 * sensitivity)
    const spread = (0.003 + Math.abs(Math.sin(index * 0.73)) * 0.007) * sensitivity
    history.push({ date: dateFromOffset(index), open, high: Math.max(open, close) * (1 + spread), low: Math.min(open, close) * (1 - spread), close, volume: Math.round(200_000 + Math.abs(Math.sin(index * 2.48 + assetIndex)) * 980_000) })
  }
  priceHistories.set(assetId, history)
  return history
}

export function assetPriceOn(assetId: string, offset: number) {
  return getPriceHistory(assetId)[Math.max(0, Math.min(offset, demoDays))]?.close ?? 0
}

export function benchmarkFactor(offset: number) {
  const progress = Math.max(0, Math.min(1, offset / demoDays))
  return marketFactor(offset) / marketAnchors[0]! - 0.092 * progress + Math.sin(progress * Math.PI * 4) * 0.013
}
