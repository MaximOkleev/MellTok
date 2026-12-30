import { apiClient } from './client'

type Profile = {
  id: number
  username: string
  role: 'ADMIN' | 'USER'
  expiresAt?: number
}

// A page-local request marker, never a credential. Only the numeric ID goes on the wire.
export type AuthResponse = Profile & { sessionKey: string }
let generation = 0

function account({ id, username, role, expiresAt }: Profile): AuthResponse {
  return { id, username, role, expiresAt, sessionKey: `${id}:${++generation}` }
}

export function currentAccount(): Promise<AuthResponse> {
  const controller = new AbortController()
  const timer = window.setTimeout(() => controller.abort(), 5000)
  return apiClient.request<Profile>('GET', '/api/auth/me', { signal: controller.signal })
    .then(account).finally(() => window.clearTimeout(timer))
}

export type AccountSession = {
  id: string
  current: boolean
  device: string
  createdAt: string
  expiresAt: string
}

export function getSessions(sessionKey: string, signal?: AbortSignal): Promise<AccountSession[]> {
  return apiClient.request<AccountSession[]>('GET', '/api/auth/sessions', { sessionKey, signal })
}

export function revokeOtherSessions(sessionKey: string): Promise<void> {
  return apiClient.request<void>('DELETE', '/api/auth/sessions', { sessionKey })
}

export function revokeSession(sessionKey: string, session: AccountSession): Promise<void> {
  if (session.current || !session.id) throw new Error('Для этого входа выберите «Выйти» в меню профиля.')
  return apiClient.request<void>('DELETE', '/api/auth/sessions/' + encodeURIComponent(session.id), { sessionKey })
}

export function logoutUser(sessionKey: string): Promise<void> {
  return apiClient.request<void>('POST', '/api/auth/logout', { sessionKey })
}

export function registerUser(username: string, password: string, invitation?: string): Promise<AuthResponse> {
  return apiClient.request<Profile>('POST', '/api/auth/register', {
    body: { username, password, invitation }
  }).then(account)
}

export function loginUser(username: string, password: string, factor?: string): Promise<AuthResponse> {
  return apiClient.request<Profile>('POST', '/api/auth/login', {
    body: { username, password, factor }
  }).then(account)
}

export function deleteOwnAccount(sessionKey: string): Promise<void> {
  return apiClient.request<void>('DELETE', '/api/auth/me', { sessionKey })
}

export function changeUserPassword(sessionKey: string, oldPassword: string, newPassword: string): Promise<AuthResponse> {
  return apiClient.request<Profile>('POST', '/api/auth/change-password', {
    sessionKey,
    body: { oldPassword, newPassword }
  }).then(account)
}

export function saveOnboardingInterests(sessionKey: string, interests: string[]): Promise<{ ok?: boolean; seeded?: number }> {
  return apiClient.request<{ ok?: boolean; seeded?: number }>('POST', '/api/auth/onboarding', {
    sessionKey,
    body: { interests }
  })
}
