/* eslint-disable */
// Auto-generated placeholder for the TGFeed API client.
// Start the backend and run: pnpm generate:api

export type RequestOptions = {
  token?: string
  signal?: AbortSignal
  headers?: HeadersInit
  body?: unknown
}

function buildUrl(pathTemplate: string, args: { path?: Record<string, unknown>; query?: Record<string, unknown> }): string {
  let path = pathTemplate
  for (const [key, value] of Object.entries(args.path || {})) {
    path = path.replace(`{${key}}`, encodeURIComponent(String(value)))
  }

  const query = new URLSearchParams()
  for (const [key, value] of Object.entries(args.query || {})) {
    if (value == null) continue
    if (Array.isArray(value)) value.forEach((item) => query.append(key, String(item)))
    else query.set(key, String(value))
  }

  const suffix = query.toString()
  return suffix ? `${path}?${suffix}` : path
}

export class ApiClient {
  constructor(private readonly baseUrl = '') {}

  async request<T>(method: string, path: string, options: RequestOptions = {}): Promise<T> {
    const headers = new Headers(options.headers)
    if (options.body !== undefined && !headers.has('Content-Type')) headers.set('Content-Type', 'application/json')
    if (options.token) headers.set('Authorization', `Bearer ${options.token}`)

    const response = await fetch(`${this.baseUrl}${path}`, {
      method,
      headers,
      signal: options.signal,
      body: options.body === undefined ? undefined : JSON.stringify(options.body)
    })

    if (!response.ok) throw new Error(await response.text() || `${response.status} ${response.statusText}`)
    if (response.status === 204) return undefined as T
    return response.json() as Promise<T>
  }
}

export const apiClient = new ApiClient()
