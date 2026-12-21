const transactions = '/portfolio/transactions'
const positions = '/portfolio/positions'
const annualReports = '/analytics/annual-reports'
const research = '/research'
const instruments = '/admin/instruments'

export const pagePaths = {
  home: '/',
  login: '/login',
  register: '/register',
  positions,
  positionResults: positions + '#results',
  transactions,
  newTransaction: transactions + '?action=new',
  importTransactions: transactions + '?action=import',
  taxes: '/portfolio/taxes',
  performance: '/analytics/performance',
  annualReports,
  annualReport: (year: number) => annualReports + '/' + year,
  research,
  researchInstrument: (id: string) => research + '/' + encodeURIComponent(id),
  watchlist: '/watchlist',
  priceAlerts: '/price-alerts',
  notifications: '/notifications',
  account: '/settings/account',
  portfolios: '/settings/portfolios',
  apiKeys: '/settings/api-keys',
  users: '/admin/users',
  instruments,
  newInstrument: instruments + '/new',
  editInstrument: (id: string) => instruments + '/' + encodeURIComponent(id) + '/edit',
  importExport: '/admin/import-export',
  marketData: '/admin/market-data',
  dataSync: '/admin/data-sync',
  instrumentMappings: '/admin/instrument-mappings',
} as const
