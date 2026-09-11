import { apiClient } from './client'

export type CurrentUser = {
  id: number
  username: string
  role: 'ADMIN' | 'USER'
  createdAt: string
}

export function getCurrentUser(token: string): Promise<CurrentUser> {
  return apiClient.request<CurrentUser>('GET', '/api/auth/me', { token })
}

