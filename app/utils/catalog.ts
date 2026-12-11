export interface CatalogProfile {
  instrument: { id: string; isin: string; symbol: string; name: string; kind: string; currency: string; sector: string; country: string }
  description: string
  issuer: string
  industry: string
  secCik: string | null
  issuerCountry: string
  companyDescription: string
  benchmark: string
  expenseRatio: string | null
  distribution: string
  replication: string
  providerSymbol: string
  quoteCurrency: string
  syncEnabled: boolean
  syncFundamentals: boolean
}
export interface Valuation { date: string; source: string; peTtm: string }
export interface Identifier { source: string; brokerId: string; isin: string | null; name: string }
export interface LegacyPrice { id: number; instrumentId: string; date: string; currency: string; close: string }
export function blankProfile(): CatalogProfile {
  return {
    instrument: { id: '', isin: '', symbol: '', name: '', kind: 'STOCK', currency: 'EUR', sector: '', country: '' },
    description: '', issuer: '', industry: '', secCik: '', issuerCountry: '', companyDescription: '', benchmark: '',
    expenseRatio: null, distribution: '', replication: '', providerSymbol: '', quoteCurrency: 'EUR',
    syncEnabled: false, syncFundamentals: false,
  }
}
export function catalogClient(baseURL: string) {
  return $fetch.create({ baseURL, credentials: 'include', retry: 0, headers: { 'X-Stockify-Request': '1' } })
}
export function catalogError(e: unknown) {
  const error = e as { statusCode?: number; response?: { status: number }; data?: { detail?: string } } | null
  const status = error?.response?.status ?? error?.statusCode
  if (error?.data?.detail) return error.data.detail
  if (status === 401) return 'Die Sitzung ist abgelaufen. Bitte erneut anmelden.'
  if (status === 403) return 'Für diese Aktion ist ein Administratorkonto erforderlich.'
  if (status === 404) return 'Die angefragte Ressource ist im Backend nicht verfügbar (HTTP 404).'
  if (status) return `Das Backend meldet einen Fehler (HTTP ${status}).`
  return 'Das Backend ist nicht erreichbar.'
}
