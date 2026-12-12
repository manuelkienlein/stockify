import { readFile, writeFile } from 'node:fs/promises'

const spec = new URL('../backend/target/openapi/openapi.json', import.meta.url)
const output = new URL('../app/shared/api/generated/stockify.ts', import.meta.url)
const {
  components: { schemas },
  paths,
} = JSON.parse(await readFile(spec, 'utf8'))
const nameOf = (key) => (key === 'java.math.BigDecimal' ? 'Decimal' : key)
const entries = (obj) =>
  Object.keys(obj)
    .sort()
    .map((key) => [key, obj[key]])

// Stockify returns complete JSON records, including null properties. Request builders
// select their writable fields separately. Fail CI on unsupported schema constructs.
function typeOf(schema) {
  if (schema.$ref) {
    const key = schema.$ref.split('/').pop()
    if (!schemas[key]) throw new Error('Unresolved OpenAPI reference ' + schema.$ref)
    return nameOf(key)
  }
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
      return (
        '{\n' +
        entries(schema.properties)
          .map(([key, value]) => '  ' + key + ': ' + typeOf(value))
          .join('\n') +
        '\n}'
      )
    }
    default:
      throw new Error('Unsupported OpenAPI schema ' + JSON.stringify(schema))
  }
}

const models = entries(schemas).map(([key, schema]) => 'export type ' + nameOf(key) + ' = ' + typeOf(schema))
const queries = []
for (const [path, methods] of entries(paths)) {
  for (const [method, operation] of entries(methods)) {
    const params = operation.parameters?.filter((parameter) => parameter.in === 'query')
    if (!params?.length) continue
    const key = JSON.stringify(method.toUpperCase() + ' ' + path)
    const fields = params
      .map((p) => '    ' + JSON.stringify(p.name) + (p.required ? ': ' : '?: ') + typeOf(p.schema))
      .sort()
    queries.push('  ' + key + ': {\n' + fields.join('\n') + '\n  }')
  }
}
const code = [
  '// Generated from Quarkus OpenAPI by npm run api:generate. Do not edit.',
  ...models,
  'export interface ApiQueries {\n' + queries.join('\n') + '\n}\n',
].join('\n\n')
if (process.argv.includes('--check')) {
  if (code !== (await readFile(output, 'utf8'))) throw new Error('API types are stale. Run npm run api:generate.')
} else {
  await writeFile(output, code)
}
