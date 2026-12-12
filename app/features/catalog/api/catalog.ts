import type { Profile as CatalogProfile } from '../../../shared/api/generated/stockify'
import { createApiClient } from '../../../shared/api/http.ts'
export type { CatalogProfile }
export type { Identifier, CatalogValuation as Valuation } from '../../../shared/api/generated/stockify'

export function blankProfile(): CatalogProfile {
  return {
    instrument: { id: '', isin: '', symbol: '', name: '', kind: 'STOCK', currency: 'EUR', sector: '', country: '' },
    description: '',
    issuerId: null,
    issuer: '',
    industry: '',
    secCik: '',
    pendingSecCik: null,
    issuerCountry: '',
    companyDescription: '',
    benchmark: '',
    expenseRatio: null,
    distribution: '',
    replication: '',
    providerSymbol: '',
    quoteCurrency: 'EUR',
    syncEnabled: false,
    syncFundamentals: false,
  }
}
export function catalogClient(baseURL: string) {
  return createApiClient(baseURL, 120_000)
}
