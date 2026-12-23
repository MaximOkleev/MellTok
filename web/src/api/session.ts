import type { AuthResponse as Auth } from './auth-api'

let account: Auth | null = null

export function readAuth(): Auth | null {
  if (account?.expiresAt && Date.now() / 1000 >= account.expiresAt) account = null
  return account
}

export function saveAuth(auth: Auth | null): void {
  account = auth
}
