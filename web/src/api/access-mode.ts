import { apiClient } from './client'

let closed = true
export const isClosedAccess = () => closed
export const offlineAllowed = () => !closed

export async function loadAccessMode(): Promise<void> {
  const controller = new AbortController()
  const timer = window.setTimeout(() => controller.abort(), 5000)
  try {
    const mode = await apiClient.request<{ closedAccess: boolean; offlineAllowed: boolean }>('GET', '/api/auth/access-mode', {
      signal: controller.signal
    })
    // Missing or malformed server information must not enable guest or offline access.
    closed = mode.closedAccess !== false || mode.offlineAllowed !== true
    try { localStorage.setItem('melltok_access_mode', closed ? 'closed' : 'open') } catch { /* Storage blocked */ }
  } catch { closed = true }
  finally { window.clearTimeout(timer) }
}
