import { ApiClient } from '../generated/api-client'

export type ApiRequestOptions = {
  sessionKey?: string
  signal?: AbortSignal
  headers?: HeadersInit
  body?: unknown
}

// nginx (production) and Vite (development) proxy /api to the backend.
export const API_BASE = (import.meta.env.VITE_API_URL || '').replace(/\/+$/, '')

export function apiUrl(path: string): string {
  return /^https?:\/\//i.test(path) ? path : `${API_BASE}${path.startsWith('/') ? '' : '/'}${path}`
}

export const apiClient = new ApiClient(API_BASE)
