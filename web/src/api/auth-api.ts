import { apiClient } from './client'

export type AuthResponse = {
  token: string
  username: string
  role: 'ADMIN' | 'USER'
  expiresAt?: number
}

export function registerUser(username: string, password: string): Promise<AuthResponse> {
  return apiClient.request<AuthResponse>('POST', '/api/auth/register', {
    body: { username, password }
  })
}

export function loginUser(username: string, password: string): Promise<AuthResponse> {
  return apiClient.request<AuthResponse>('POST', '/api/auth/login', {
    body: { username, password }
  })
}

export function deleteOwnAccount(token: string): Promise<void> {
  return apiClient.request<void>('DELETE', '/api/auth/me', { token })
}

export function changeUserPassword(token: string, oldPassword: string, newPassword: string): Promise<AuthResponse> {
  return apiClient.request<AuthResponse>('POST', '/api/auth/change-password', {
    token,
    body: { oldPassword, newPassword }
  })
}

export function saveOnboardingInterests(token: string, interests: string[]): Promise<{ ok?: boolean; seeded?: number }> {
  return apiClient.request<{ ok?: boolean; seeded?: number }>('POST', '/api/auth/onboarding', {
    token,
    body: { interests }
  })
}
