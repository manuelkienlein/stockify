import type { BatchRun, PullStatus } from '../../../shared/api/generated/stockify'

export function catalogProgress(pull: Pick<PullStatus, 'state' | 'stage' | 'changed'>) {
  switch (pull.state) {
    case 'IDLE':
      return 'Bereit für den ersten Import'
    case 'QUEUED':
      return 'Abgleich vorgemerkt'
    case 'RUNNING':
      if (pull.stage === 'IMPORTING') return 'Daten werden geprüft und übernommen'
      if (pull.stage === 'DOWNLOADING') return 'Katalog wird heruntergeladen'
      return 'Abgleich läuft'
    case 'SUCCEEDED':
      return pull.changed === 0
        ? 'Bereits aktuell'
        : pull.changed === 1
          ? '1 Änderung übernommen'
          : `${pull.changed} Änderungen übernommen`
    case 'FAILED':
      return 'Abgleich fehlgeschlagen'
  }
}

export function syncProgress(run: Pick<BatchRun, 'outcomes'>) {
  const counts = { saved: 0, current: 0, empty: 0, failed: 0, records: 0 }
  for (const result of run.outcomes) {
    counts.records += result.saved
    if (result.state === 'FAILED') counts.failed++
    else if (result.state === 'NO_DATA') counts.empty++
    else if (result.saved === 0) counts.current++
    else counts.saved++
  }
  return counts
}
