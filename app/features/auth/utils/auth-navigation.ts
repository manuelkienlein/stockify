const appOrigin = 'https://stockify.local'

export function authReturnPath(value: unknown): string {
  if (
    typeof value !== 'string' ||
    !value.startsWith('/') ||
    value.startsWith('//') ||
    // eslint-disable-next-line no-control-regex -- reject control characters in user input
    /[\\\u0000-\u0020\u007f]/.test(value)
  )
    return '/'

  const url = new URL(value, appOrigin)
  if (url.origin !== appOrigin || isAuthPage(url.pathname)) return '/'

  return url.pathname + url.search + url.hash
}

export function isAuthPage(path: string) {
  const name = path.replace(/\/+$/, '')
  return name === '/login' || name === '/register'
}
