export function createApiClient(baseURL: string, timeout = 20_000) {
  return $fetch.create({
    baseURL,
    retry: 0,
    timeout,
    credentials: 'include',
    cache: 'no-store',
    headers: { 'X-Stockify-Request': '1' },
  })
}

export interface Page<T> {
  items: T[]
  total: number
}

export async function readPages<T>(load: (offset: number) => Promise<Page<T>>) {
  const items: T[] = []
  while (true) {
    const page = await load(items.length)
    items.push(...page.items)
    if (!page.items.length || items.length >= page.total) return items
  }
}

export function apiError(e: unknown) {
  const error = e as { statusCode?: number; response?: { status: number }; data?: { detail?: string } } | null
  const status = error?.response?.status ?? error?.statusCode
  if (error?.data?.detail) return error.data.detail
  if (status === 401) return 'Die Sitzung ist abgelaufen. Bitte erneut anmelden.'
  if (status === 403) return 'Für diese Aktion ist ein Administratorkonto erforderlich.'
  if (status === 404) return 'Die angefragte Ressource ist im Backend nicht verfügbar (HTTP 404).'
  if (status) return `Das Backend meldet einen Fehler (HTTP ${status}).`
  return 'Das Backend ist nicht erreichbar.'
}
