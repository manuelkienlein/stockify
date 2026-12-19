import type { Mode, SyncSource } from '../../../shared/api/generated/stockify'

export function syncSource(connected: boolean, direct: boolean): SyncSource {
  return connected && !direct ? 'MARKET_DATA' : 'DIRECT'
}

export function sourceLabel(source: SyncSource | null, mode: Mode) {
  if (!source) return 'Quelle unbekannt'
  if (source === 'MARKET_DATA') return 'Market Data'
  return mode === 'SEC_REPORTS' ? 'SEC EDGAR direkt' : 'EODHD direkt'
}
