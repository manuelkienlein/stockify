import { operations, type Selection } from '../../../shared/api/generated/stockify.ts'
import { apiPath, createApiClient } from '../../../shared/api/http.ts'

export function uploadIssue(file: File) {
  if (!/\.(zip|csv)$/i.test(file.name)) return 'Bitte eine CSV- oder ZIP-Datei auswählen.'
  if (file.size === 0) return 'Die Datei ist leer.'
  if (file.size > 512 * 1024 * 1024) return 'Maximal 512 MiB pro Datei.'
  return ''
}

export function exchangeApi(base: string) {
  const api = createApiClient(base, 31 * 60 * 1000)
  async function exportData(selection: Selection, format: 'csv' | 'zip') {
    const response = await fetch(base.replace(/\/$/, '') + apiPath('exportCatalog', { format }), {
      method: operations.exportCatalog.method,
      credentials: 'include',
      cache: 'no-store',
      headers: { 'Content-Type': 'application/json', 'X-Stockify-Request': '1' },
      body: JSON.stringify(selection),
    })
    if (!response.ok) throw { statusCode: response.status, data: await response.json().catch(() => null) }
    const filename = /filename=([a-z0-9_-]+\.(?:csv|zip))/i.exec(response.headers.get('Content-Disposition') ?? '')?.[1]
    const blob = await response.blob()
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = filename ?? `stockify-market-data.${format}`
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 60_000)
  }

  return {
    exportData,
    importData(file: File, preview: boolean) {
      const format = /\.csv$/i.test(file.name) ? 'csv' : 'zip'
      return api('importCatalog', { path: { format }, query: { preview }, body: file })
    },
  }
}
