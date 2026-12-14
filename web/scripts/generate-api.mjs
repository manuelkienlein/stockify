import { readFile, writeFile } from 'node:fs/promises'

const spec = new URL('../../core/src/main/resources/META-INF/openapi.json', import.meta.url)
const output = new URL('../app/shared/api/generated/stockify.ts', import.meta.url)
const document = JSON.parse(await readFile(spec, 'utf8'))
const {
  paths,
  components: { schemas },
} = document
const entries = (obj) =>
  Object.keys(obj)
    .sort()
    .map((key) => [key, obj[key]])

function resolve(item) {
  if (!item.$ref) return item
  const parts = item.$ref.split('/')
  if (parts.shift() !== '#') throw new Error('Expected a local reference ' + item.$ref)
  const target = parts.reduce((node, key) => node?.[key], document)
  if (!target) throw new Error('Unresolved OpenAPI reference ' + item.$ref)
  return target
}

function typeOf(schema) {
  if (schema.$ref) {
    resolve(schema)
    return schema.$ref.split('/').pop()
  }
  if (schema.format === 'binary') return 'Blob'
  if (schema.enum) return schema.enum.map((item) => JSON.stringify(item)).join(' | ')
  if (schema.anyOf || schema.oneOf) return (schema.anyOf || schema.oneOf).map(typeOf).join(' | ')
  if (Array.isArray(schema.type)) return schema.type.map((type) => typeOf({ ...schema, type })).join(' | ')
  switch (schema.type) {
    case 'null':
    case 'string':
    case 'boolean':
    case 'number':
      return schema.type
    case 'integer':
      return 'number'
    case 'array':
      return 'Array<' + typeOf(schema.items) + '>'
    case 'object': {
      if (schema.additionalProperties) return 'Record<string, ' + typeOf(schema.additionalProperties) + '>'
      const properties = entries(schema.properties).map(
        ([key, value]) => '  ' + key + (schema.required?.includes(key) ? ': ' : '?: ') + typeOf(value),
      )
      return '{\n' + properties.join('\n') + '\n}'
    }
    default:
      throw new Error('Unsupported OpenAPI schema ' + JSON.stringify(schema))
  }
}

function parameters(params, location) {
  const values = params.filter((p) => p.in === location)
  if (!values.length) return location + '?: never'
  const fields = values.map((p) => p.name + (p.required ? ': ' : '?: ') + typeOf(p.schema))
  return location + (values.some((p) => p.required) ? '' : '?') + ': { ' + fields.join('; ') + ' }'
}

function contentType(body) {
  if (!body?.content) return 'void'
  return [...new Set(Object.values(body.content).map((media) => typeOf(media.schema)))].join(' | ')
}

const models = entries(schemas).map(([key, schema]) => 'export type ' + key + ' = ' + typeOf(schema))
const ids = new Set()
const routes = []
const requests = []
const responses = []
for (const [path, methods] of entries(paths)) {
  for (const [method, operation] of entries(methods)) {
    const { operationId: id, requestBody: body } = operation
    if (!id || ids.has(id)) throw new Error('Missing or duplicate operationId at ' + method + ' ' + path)
    ids.add(id)
    const params = (operation.parameters ?? []).map(resolve)
    const success = entries(operation.responses).filter(([status]) => status.startsWith('2'))
    if (!success.length) throw new Error('No success response for ' + id)
    for (const response of Object.values(operation.responses)) resolve(response)
    if (operation.deprecated) continue
    const fields = [
      parameters(params, 'path'),
      parameters(params, 'query'),
      body ? 'body' + (body.required ? ': ' : '?: ') + contentType(body) : 'body?: never',
    ]
    routes.push('  ' + id + ": { method: '" + method.toUpperCase() + "', path: '" + path + "' },")
    requests.push('  ' + id + ': { ' + fields.join('; ') + ' }')
    responses.push('  ' + id + ': ' + success.map(([, value]) => contentType(resolve(value))).join(' | '))
  }
}
const code = [
  '// Generated from META-INF/openapi.json by npm run api:generate. Do not edit.',
  ...models,
  'export const operations = {\n' + routes.join('\n') + '\n} as const',
  'export interface ApiRequests {\n' + requests.join('\n') + '\n}',
  'export interface ApiResponses {\n' + responses.join('\n') + '\n}\n',
].join('\n\n')
if (process.argv.includes('--check')) {
  if (code !== (await readFile(output, 'utf8'))) throw new Error('API types are stale. Run npm run api:generate.')
} else {
  await writeFile(output, code)
}
