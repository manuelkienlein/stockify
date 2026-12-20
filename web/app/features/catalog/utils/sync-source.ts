import type { Mode, Provider, SyncSource } from '../../../shared/api/generated/stockify'

export function syncSource(connected: boolean, direct: boolean): SyncSource {
  return connected && !direct ? 'MARKET_DATA' : 'DIRECT'
}

export function sourceLabel(source: SyncSource | null, mode: Mode) {
  if (!source) return 'Quelle unbekannt'
  if (source === 'MARKET_DATA') return 'Market Data'
  return mode === 'SEC_REPORTS' ? 'SEC EDGAR direkt' : 'EODHD direkt'
}

export function reportSources(connected: boolean) {
  const sources: SyncSource[] = connected ? ['MARKET_DATA', 'DIRECT'] : ['DIRECT']
  const providers: Provider[] = ['SEC', 'EODHD']
  return sources.flatMap((source) =>
    providers.map((provider) => {
      const name = provider === 'SEC' ? 'SEC EDGAR' : 'EODHD'
      return {
        source,
        provider,
        label: source === 'MARKET_DATA' ? 'Market Data · ' + name : name + ' direkt',
      }
    }),
  )
}
