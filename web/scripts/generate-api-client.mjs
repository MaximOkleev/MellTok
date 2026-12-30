import { mkdir, readFile, writeFile } from 'node:fs/promises'
import { pathToFileURL } from 'node:url'

const openApiUrl = process.env.OPENAPI_URL ?? 'http://localhost:8080/api-docs'
const outputUrl = new URL('../src/generated/api-client.ts', import.meta.url)

const methods = ['get', 'post', 'put', 'patch', 'delete']

function banner(spec) {
  const title = spec.info?.title || 'OpenAPI'
  const version = spec.info?.version || 'unknown'
  return `/* eslint-disable */\n// Auto-generated from ${title} ${version}.\n// Run: pnpm generate:api\nimport { apiErrorFromResponse } from '../api/errors'\n\n`
}

function safeName(value, fallback = 'GeneratedType') {
  const name = String(value || fallback)
    .replace(/[^a-zA-Z0-9_]/g, '_')
    .replace(/^([0-9])/, '_$1')
  return name || fallback
}

function literal(value) {
  return JSON.stringify(value)
}

function refName(ref) {
  return safeName(ref.split('/').pop())
}

export function tsType(schema) {
  if (!schema) return 'unknown'
  if (schema.$ref) return refName(schema.$ref)
  if (schema.oneOf) return schema.oneOf.map(tsType).join(' | ') || 'unknown'
  if (schema.anyOf) return schema.anyOf.map(tsType).join(' | ') || 'unknown'
  if (schema.allOf) return schema.allOf.map(tsType).join(' & ') || 'unknown'
  if (schema.enum) return schema.enum.map(literal).join(' | ') || 'string'

  if (Array.isArray(schema.type)) {
    return [...new Set(schema.type.map(type => tsType({ ...schema, type, nullable: false })))].join(' | ')
  }
  if (schema.type === 'null') return 'null'

  const nullable = schema.nullable ? ' | null' : ''
  if (schema.type === 'array') return `Array<${tsType(schema.items)}>${nullable}`
  if (schema.type === 'integer' || schema.type === 'number') return `number${nullable}`
  if (schema.type === 'boolean') return `boolean${nullable}`
  if (schema.type === 'string') return `string${nullable}`
  if (schema.type === 'object' || schema.properties) {
    const required = new Set(schema.required || [])
    const properties = Object.entries(schema.properties || {})
      .map(([key, property]) => `  ${JSON.stringify(key)}${required.has(key) ? '' : '?'}: ${tsType(property)}`)
      .join('\n')
    if (properties) return `{\n${properties}\n}${nullable}`
    if (schema.additionalProperties && schema.additionalProperties !== true) {
      return `Record<string, ${tsType(schema.additionalProperties)}>${nullable}`
    }
    return `Record<string, unknown>${nullable}`
  }

  return `unknown${nullable}`
}

function schemaTypeDeclarations(spec) {
  const schemas = spec.components?.schemas || {}
  return Object.entries(schemas)
    .map(([name, schema]) => {
      const typeName = safeName(name)
      if (schema.type === 'object' || schema.properties) {
        const required = new Set(schema.required || [])
        const properties = Object.entries(schema.properties || {})
          .map(([key, property]) => `  ${JSON.stringify(key)}${required.has(key) ? '' : '?'}: ${tsType(property)}`)
          .join('\n')
        return `export interface ${typeName} {\n${properties}\n}`
      }
      return `export type ${typeName} = ${tsType(schema)}`
    })
    .join('\n\n')
}

function contentSchema(content) {
  return content?.['application/json']?.schema || content?.['*/*']?.schema
}

function responseType(operation) {
  const responses = operation.responses || {}
  const successCode = Object.keys(responses).filter((code) => /^2\d\d$/.test(code)).sort()[0]
  const response = responses[successCode] || responses.default
  if (!response || responses['204'] === response) return 'void'
  return tsType(contentSchema(response.content))
}

function requestBodyType(operation) {
  const schema = contentSchema(operation.requestBody?.content)
  return schema ? tsType(schema) : null
}

function operationName(method, path, operation, usedNames) {
  const base = operation.operationId || `${method}_${path}`
  let name = safeName(base)
  name = name.charAt(0).toLowerCase() + name.slice(1)
  if (!usedNames.has(name)) {
    usedNames.add(name)
    return name
  }

  let index = 2
  while (usedNames.has(`${name}${index}`)) index += 1
  const unique = `${name}${index}`
  usedNames.add(unique)
  return unique
}

function collectParameters(pathItem, operation) {
  return [...(pathItem.parameters || []), ...(operation.parameters || [])]
}

function paramsShape(parameters, kind) {
  const params = parameters.filter((param) => param.in === kind)
  if (params.length === 0) return null
  return `{ ${params.map((param) => `${JSON.stringify(param.name)}${param.required ? '' : '?'}: ${tsType(param.schema)}`).join('; ')} }`
}

function operations(spec) {
  const usedNames = new Set()
  const blocks = []

  for (const [path, pathItem] of Object.entries(spec.paths || {})) {
    for (const method of methods) {
      const operation = pathItem[method]
      if (!operation) continue

      const name = operationName(method, path, operation, usedNames)
      const parameters = collectParameters(pathItem, operation)
      const pathType = paramsShape(parameters, 'path')
      const queryType = paramsShape(parameters, 'query')
      const bodyType = requestBodyType(operation)
      const resultType = responseType(operation)
      const argsFields = [
        pathType ? `path: ${pathType}` : null,
        queryType ? `query?: ${queryType}` : null,
        bodyType ? `body: ${bodyType}` : null
      ].filter(Boolean)
      const argsType = argsFields.length > 0 ? `{ ${argsFields.join('; ')} }` : 'Record<string, never>'

      blocks.push(`  async ${name}(args: ${argsType} = {} as ${argsType}, options: RequestOptions = {}): Promise<${resultType}> {\n    return this.request<${resultType}>(${literal(method.toUpperCase())}, buildUrl(${literal(path)}, ${pathType || queryType ? 'args' : '{}'}), { ...options${bodyType ? ', body: args.body' : ''} })\n  }`)
    }
  }

  return blocks.join('\n\n')
}

function runtime(spec) {
  return `export type RequestOptions = {\n  sessionKey?: string\n  signal?: AbortSignal\n  headers?: HeadersInit\n  body?: unknown\n}\n\nfunction buildUrl(pathTemplate: string, args: { path?: Record<string, unknown>; query?: Record<string, unknown> }): string {\n  let path = pathTemplate\n  for (const [key, value] of Object.entries(args.path || {})) {\n    path = path.replace(\`{\${key}}\`, encodeURIComponent(String(value)))\n  }\n\n  const query = new URLSearchParams()\n  for (const [key, value] of Object.entries(args.query || {})) {\n    if (value == null) continue\n    if (Array.isArray(value)) value.forEach((item) => query.append(key, String(item)))\n    else query.set(key, String(value))\n  }\n\n  const suffix = query.toString()\n  return suffix ? \`\${path}?\${suffix}\` : path\n}\n\nexport class ApiClient {\n  constructor(private readonly baseUrl = '') {}\n\n  async request<T>(method: string, path: string, options: RequestOptions = {}): Promise<T> {\n    const headers = new Headers(options.headers)\n    if (options.body !== undefined && !(options.body instanceof FormData) && !headers.has('Content-Type')) {\n      headers.set('Content-Type', 'application/json')\n    }\n    if (options.sessionKey) headers.set('X-MellTok-User', options.sessionKey.split(':')[0])\n    if (method !== 'GET' && method !== 'HEAD') headers.set('X-MellTok-Request', '1')\n\n    const response = await fetch(\`\${this.baseUrl}\${path}\`, {\n      method,\n      credentials: options.sessionKey || path.startsWith('/api/auth/') ? 'include' : 'omit',\n      headers,\n      signal: options.signal,\n      body: options.body === undefined\n        ? undefined\n        : options.body instanceof FormData\n          ? options.body\n          : JSON.stringify(options.body)\n    })\n\n    if (!response.ok) {\n      const error = await apiErrorFromResponse(response)\n      if (error.status === 401 && options.sessionKey) window.dispatchEvent(new CustomEvent('melltok:auth-expired', { detail: { error, sessionKey: options.sessionKey } }))\n      throw error\n    }\n    if (response.status === 204) return undefined as T\n    return response.json() as Promise<T>\n  }\n\n${operations(spec)}\n}\n\nexport const apiClient = new ApiClient()\n`
}

async function main() {
  let spec
  if (process.env.OPENAPI_FILE) {
    spec = JSON.parse(await readFile(process.env.OPENAPI_FILE, 'utf8'))
  } else {
    const response = await fetch(openApiUrl)
    if (!response.ok) {
      throw new Error(`Failed to load OpenAPI schema from ${openApiUrl}: ${response.status} ${response.statusText}`)
    }
    spec = await response.json()
  }
  const source = `${banner(spec)}${schemaTypeDeclarations(spec)}\n\n${runtime(spec)}`
  await mkdir(new URL('../src/generated/', import.meta.url), { recursive: true })
  await writeFile(outputUrl, source)
  console.log(`Generated ${outputUrl.pathname} from ${openApiUrl}`)
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  main().catch((error) => {
    console.error(error)
    process.exit(1)
  })
}
