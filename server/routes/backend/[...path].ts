export default defineEventHandler((event) => {
  const incoming = getRequestURL(event)
  const target = new URL(useRuntimeConfig(event).backendBase)
  target.pathname = incoming.pathname.slice('/backend'.length)
  target.search = incoming.search
  if (!target.pathname.startsWith('/api/v1/') && target.pathname !== '/q/health/ready') {
    throw createError({ statusCode: 404 })
  }
  return proxyRequest(event, target.toString(), {
    streamRequest: target.pathname === '/api/v1/catalog/exchange/import/zip',
  })
})
