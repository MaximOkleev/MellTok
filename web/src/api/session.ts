import { type AuthResponse as Auth } from './auth-api'

const STORAGE_KEY = 'melltok_auth'

export function readAuth(): Auth | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) return null

    const auth = JSON.parse(raw) as Auth
    if (auth.expiresAt && Date.now() / 1000 > auth.expiresAt) {
      localStorage.removeItem(STORAGE_KEY)
      return null
    }

    return auth
  } catch {
    return null
  }
}

export function saveAuth(auth: Auth | null): void {
  if (auth) localStorage.setItem(STORAGE_KEY, JSON.stringify(auth))
  else localStorage.removeItem(STORAGE_KEY)
}
