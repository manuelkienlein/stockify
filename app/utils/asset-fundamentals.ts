export interface FiscalYear {
  year: number
  revenue: number
  operatingIncome: number
  freeCashFlow: number
  margin: number
  earningsPerShare: number
  priceEarnings: number
}

interface FinancialExample {
  revenue: readonly number[]
  margin: number
  cashFlowMargin: number
  latestEarningsPerShare: number
  latestPriceEarnings: number
}

// Illustrative company data. Monetary values are modeled in EUR or EUR billions.
const financialExamples: Record<string, FinancialExample> = {
  aapl: { revenue: [329, 357, 348, 361, 384], margin: 31, cashFlowMargin: 24, latestEarningsPerShare: 6.74, latestPriceEarnings: 30.5 },
  msft: { revenue: [145, 178, 197, 232, 265], margin: 45, cashFlowMargin: 29, latestEarningsPerShare: 12.35, latestPriceEarnings: 34.8 },
  nvda: { revenue: [15, 23, 24, 55, 119], margin: 59, cashFlowMargin: 43, latestEarningsPerShare: 3.42, latestPriceEarnings: 39.5 },
  sap: { revenue: [26, 30, 31, 34, 37], margin: 26, cashFlowMargin: 19, latestEarningsPerShare: 5.84, latestPriceEarnings: 37.5 },
  asml: { revenue: [19, 21, 28, 29, 33], margin: 34, cashFlowMargin: 27, latestEarningsPerShare: 24.7, latestPriceEarnings: 31.7 },
  amzn: { revenue: [395, 485, 529, 575, 631], margin: 12, cashFlowMargin: 6, latestEarningsPerShare: 5.45, latestPriceEarnings: 34.1 },
  googl: { revenue: [223, 268, 283, 322, 365], margin: 32, cashFlowMargin: 20, latestEarningsPerShare: 8.15, latestPriceEarnings: 24.1 },
  brkb: { revenue: [248, 281, 322, 339, 355], margin: 13, cashFlowMargin: 8, latestEarningsPerShare: 25.7, latestPriceEarnings: 16.9 },
  novo: { revenue: [18, 24, 30, 38, 42], margin: 44, cashFlowMargin: 31, latestEarningsPerShare: 2.67, latestPriceEarnings: 19.5 },
  tsla: { revenue: [45, 72, 86, 89, 84], margin: 9, cashFlowMargin: 5, latestEarningsPerShare: 2.35, latestPriceEarnings: 96.2 },
}

export function getFinancialYears(assetId: string): FiscalYear[] {
  const example = financialExamples[assetId]
  if (!example) return []

  const marginOffsets = [-3.1, -0.5, -4.5, -1.7, 0]
  const cashFlowOffsets = [-1.4, 0.1, -2.3, -0.8, 0]
  const multiples = [0.92, 0.79, 0.94, 1.07, 1]
  const fullYearRevenue = example.revenue.at(-1)!

  return example.revenue.map((revenue, index) => {
    const margin = example.margin + marginOffsets[index]!
    const freeCashFlowMargin = example.cashFlowMargin + cashFlowOffsets[index]!
    const earningsScale = (revenue * margin) / (fullYearRevenue * example.margin)

    return {
      year: 2021 + index,
      revenue,
      operatingIncome: revenue * margin / 100,
      freeCashFlow: revenue * freeCashFlowMargin / 100,
      margin,
      earningsPerShare: example.latestEarningsPerShare * earningsScale,
      priceEarnings: example.latestPriceEarnings * multiples[index]!,
    }
  })
}

export interface Weight {
  label: string
  share: number
}

export interface FundDistribution {
  exDate: string
  payDate: string
  amount: number
}

export interface FundProfile {
  issuer: string
  index: string
  expenseRatio: number
  allocation: 'Thesaurierend' | 'Ausschüttend'
  distributionFrequency?: string
  replication: string
  shareClassCurrency: string
  hedging: string
  domicile: string
  inception: string
  amountManaged: number
  holdingsCount: number
  regions: Weight[]
  segments: Weight[]
  holdings: Weight[]
  distributions: FundDistribution[]
  source: string
}

function weights(values: [string, number][]): Weight[] {
  return values.map(([label, share]) => ({ label, share }))
}

// The provider links back the profile terms. Volume, position weights and payouts are synthetic.
const fundProfiles: Record<string, FundProfile> = {
  vwce: {
    issuer: 'Vanguard', index: 'FTSE All-World Index', expenseRatio: 0.14,
    allocation: 'Thesaurierend', replication: 'Physisch · Sampling', shareClassCurrency: 'USD',
    hedging: 'Keine EUR-Absicherung', domicile: 'Irland', inception: '2019-07-23',
    amountManaged: 64_300_000_000, holdingsCount: 3620,
    regions: weights([['USA', 62], ['Japan', 6], ['Vereinigtes Königreich', 4], ['China', 3], ['Kanada', 3], ['Übrige Länder', 22]]),
    segments: weights([['Technologie', 27], ['Finanzen', 16], ['Industrie', 11], ['Zyklischer Konsum', 11], ['Gesundheit', 9], ['Übrige Sektoren', 26]]),
    holdings: weights([['NVIDIA', 4.3], ['Apple', 3.8], ['Microsoft', 3.6], ['Amazon', 2.2], ['Alphabet', 2.0]]),
    distributions: [], source: 'https://www.vanguard.co.uk/professional/product/etf/equity/9679/IE00BK5BQT80',
  },
  vusa: {
    issuer: 'Vanguard', index: 'S&P 500 Net Total Return', expenseRatio: 0.07,
    allocation: 'Ausschüttend', distributionFrequency: 'Vierteljährlich', replication: 'Physisch', shareClassCurrency: 'USD',
    hedging: 'Keine EUR-Absicherung', domicile: 'Irland', inception: '2012-05-22',
    amountManaged: 47_800_000_000, holdingsCount: 504,
    regions: weights([['USA', 100]]),
    segments: weights([['Technologie', 33], ['Finanzen', 14], ['Gesundheit', 11], ['Zyklischer Konsum', 10], ['Kommunikation', 9], ['Übrige Sektoren', 23]]),
    holdings: weights([['NVIDIA', 7.1], ['Apple', 6.1], ['Microsoft', 5.8], ['Amazon', 3.5], ['Meta Platforms', 2.6]]),
    distributions: [
      { exDate: '2025-03-20', payDate: '2025-04-02', amount: 0.28 },
      { exDate: '2025-06-19', payDate: '2025-07-02', amount: 0.29 },
      { exDate: '2025-09-18', payDate: '2025-10-01', amount: 0.27 },
      { exDate: '2025-12-18', payDate: '2025-12-31', amount: 0.32 },
      { exDate: '2026-03-19', payDate: '2026-04-01', amount: 0.30 },
      { exDate: '2026-06-18', payDate: '2026-07-01', amount: 0.32 },
      { exDate: '2026-09-17', payDate: '2026-09-30', amount: 0.31 },
    ],
    source: 'https://www.vanguard.co.uk/professional/product/etf/equity/9503/IE00B3XXRP09',
  },
  ibci: {
    issuer: 'iShares', index: 'Bloomberg Euro Government Inflation-Linked Bond Index (EUR)', expenseRatio: 0.09,
    allocation: 'Thesaurierend', replication: 'Physisch · Sampling', shareClassCurrency: 'EUR',
    hedging: 'Euro-Anleihen', domicile: 'Irland', inception: '2005-11-18',
    amountManaged: 1_840_000_000, holdingsCount: 39,
    regions: weights([['Frankreich', 43], ['Italien', 30], ['Deutschland', 12], ['Spanien', 11], ['Übrige Länder', 4]]),
    segments: weights([['Inflationsindexierte Staatsanleihen', 99.4], ['Cash und Übrige', 0.6]]),
    holdings: weights([['Frankreich (Staat)', 43], ['Italien (Staat)', 30], ['Deutschland (Staat)', 12], ['Spanien (Staat)', 11]]),
    distributions: [], source: 'https://www.ishares.com/de/privatanleger/de/produkte/251739/ishares-euro-inflation-linked-government-bond-ucits-etf',
  },
  euna: {
    issuer: 'iShares', index: 'Bloomberg Global Aggregate Bond Index', expenseRatio: 0.10,
    allocation: 'Thesaurierend', replication: 'Physisch · Sampling', shareClassCurrency: 'EUR',
    hedging: 'EUR-abgesichert', domicile: 'Irland', inception: '2017-11-21',
    amountManaged: 12_500_000_000, holdingsCount: 18_920,
    regions: weights([['USA', 39], ['Japan', 12], ['China', 8], ['Frankreich', 6], ['Deutschland', 5], ['Übrige Länder', 30]]),
    segments: weights([['Staatsanleihen', 55], ['Unternehmensanleihen', 21], ['Verbriefte Anleihen', 12], ['Regierungsnahe Anleihen', 9], ['Übrige', 3]]),
    holdings: weights([['USA (Staat)', 20.5], ['Japan (Staat)', 9.5], ['China (Staat)', 5.0], ['Frankreich (Staat)', 4.0], ['Deutschland (Staat)', 3.7]]),
    distributions: [], source: 'https://www.ishares.com/de/professionelle-anleger/de/produkte/291770/ishares-core-global-aggregate-bond-ucits-etf-aggh-hedged',
  },
}

export function getFundProfile(assetId: string): FundProfile | undefined {
  return fundProfiles[assetId]
}
