import { apiUrl } from './client'
import { apiErrorFromResponse, getUserErrorMessage } from './errors'

type ApiInit = RequestInit & {
  retries?: number
  retryUnsafe?: boolean
}

export type NetworkStatus = {
  online: boolean
  retrying: boolean
  message: string
}

export async function readError(response: Response): Promise<string> {
  return getUserErrorMessage(await apiErrorFromResponse(response))
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => window.setTimeout(resolve, ms))
}

function emitNetworkStatus(status: Partial<NetworkStatus>): void {
  window.dispatchEvent(new CustomEvent('melltok:network-status', { detail: status }))
}

function isRetryableStatus(status: number): boolean {
  return status === 408 || status === 429 || status >= 500
}

function shouldRetryRequest(method: string, init: ApiInit): boolean {
  if (init.keepalive) return false
  if (init.retryUnsafe) return true
  return method === 'GET' || method === 'HEAD'
}

export async function api(path: string, init: ApiInit = {}, sessionKey?: string): Promise<Response> {
  const headers = new Headers(init.headers)
  const method = (init.method || 'GET').toUpperCase()
  const retries = init.retries ?? (shouldRetryRequest(method, init) ? 2 : 0)

  if (init.body !== undefined && !(init.body instanceof FormData) && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json')
  }

  if (sessionKey) headers.set('X-MellTok-User', sessionKey.split(':')[0])
  if (method !== 'GET' && method !== 'HEAD') headers.set('X-MellTok-Request', '1')

  for (let attempt = 0; attempt <= retries; attempt++) {
    try {
      if (!navigator.onLine) throw new TypeError('offline')
      const response = await fetch(apiUrl(path), { ...init, headers, credentials: sessionKey ? 'include' : 'omit' })
      if (attempt < retries && isRetryableStatus(response.status)) {
        emitNetworkStatus({ online: true, retrying: true, message: 'Повторная попытка...' })
        await sleep(Math.min(5000, 500 * 2 ** attempt))
        continue
      }
      emitNetworkStatus({ online: true, retrying: false, message: '' })
      if (response.status === 401 && sessionKey) {
        window.dispatchEvent(new CustomEvent('melltok:auth-expired', { detail: { sessionKey } }))
      }
      return response
    } catch (err) {
      if ((err as Error).name === 'AbortError') throw err
      if (attempt >= retries) {
        emitNetworkStatus({
          online: navigator.onLine,
          retrying: false,
          message: navigator.onLine ? 'Видео временно недоступно' : 'Соединение потеряно'
        })
        throw err
      }
      emitNetworkStatus({
        online: navigator.onLine,
        retrying: true,
        message: navigator.onLine ? 'Повторная попытка...' : 'Соединение потеряно. Повторная попытка...'
      })
      await sleep(Math.min(5000, 500 * 2 ** attempt))
    }
  }

  throw new TypeError('Network request failed')
}
