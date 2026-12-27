import { useMemo, useState, type RefObject } from 'react'
import {
  deleteUser as deleteUserRequest, deleteVideo as deleteVideoRequest, getAdminMediaVideo,
  getAdminUsers, updateUserRole as updateUserRoleRequest, type AdminUserDto as AdminUser
} from '../api/admin-api'
import { getUserErrorMessage } from '../api/errors'
import {
  getVideoReports, resolveVideoReport, restoreReportedVideo as restoreReportedVideoRequest,
  type VideoReportDto as VideoReport
} from '../api/report-api'
import { type VideoDto as Video } from '../api/video-api'
import { type AuthResponse as Auth } from '../api/auth-api'
import { type Role, type Setter } from '../app/types'

type Options = {
  auth: Auth | null
  setVideos: Setter<Video[]>
  setSelectedId: Setter<number | null>
  setBusy: Setter<boolean>
  setMessage: Setter<string>
  setError: Setter<string>
  adminActive: RefObject<boolean>
  setAdminPreview: Setter<Video | null>
  sessionKeyRef: RefObject<string | undefined>
  logout: () => void
  loadStats: (sessionKey?: string) => Promise<void>
}

export function useModeration({
  auth, setVideos, setSelectedId, setBusy, setMessage, setError, adminActive, setAdminPreview,
  sessionKeyRef, logout, loadStats
}: Options) {
  const [adminUsers, setAdminUsers] = useState<AdminUser[]>([])
  const [userSearch, setUserSearch] = useState('')

  const [adminReports, setAdminReports] = useState<VideoReport[]>([])

  const filteredUsers = useMemo(
      () =>
          adminUsers.filter((user) =>
              user.username.toLowerCase().includes(userSearch.trim().toLowerCase())
          ),
      [adminUsers, userSearch]
  )

  async function loadReports(): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') return

    setBusy(true)
    setError('')

    try {
      const reports = await getVideoReports(auth.sessionKey)
      setAdminReports(Array.isArray(reports) ? reports : [])
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось загрузить жалобы'))
    } finally {
      setBusy(false)
    }
  }

  async function closeReport(reportId: number): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') return

    try {
      await resolveVideoReport(reportId, auth.sessionKey, 'close')

      setAdminReports((current) => current.filter((report) => report.id !== reportId))
      await loadStats(auth.sessionKey)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось закрыть жалобу'))
    }
  }

  async function openReportedVideo(videoId: number): Promise<void> {

    setBusy(true)
    setError('')
    setMessage('')

    try {
      if (!auth?.sessionKey || auth.role !== 'ADMIN') return
      const video = await getAdminMediaVideo(auth.sessionKey, videoId)
      if(sessionKeyRef.current===auth.sessionKey && adminActive.current)setAdminPreview(video)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось открыть видео из жалобы'))
    } finally {
      setBusy(false)
    }
  }

  async function restoreReportedVideo(report: VideoReport): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') return
    const ok = window.confirm(`Вернуть видео #${report.videoId} в публичную ленту и отклонить все открытые жалобы на него?`)
    if (!ok) return

    try {
      await restoreReportedVideoRequest(report.id, auth.sessionKey)
      setAdminReports((current) => current.filter((item) => item.videoId !== report.videoId))
      setVideos((current) => current.map((video) => video.id === report.videoId ? { ...video, status: 'ACTIVE' } : video))
      setMessage(`Видео #${report.videoId} возвращено в ленту.`)
      await loadStats(auth.sessionKey)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось вернуть видео в ленту'))
    }
  }

  async function deleteReportedVideo(report: VideoReport): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') return

    const ok = window.confirm(`Удалить видео #${report.videoId} и закрыть жалобу?`)
    if (!ok) return

    setBusy(true)
    setError('')
    setMessage('')

    try {
      await deleteVideoRequest(auth.sessionKey, report.videoId)

      // Deletion removes all reports for this video on the backend.
      setAdminReports((current) => current.filter((item) => item.videoId !== report.videoId))
      setVideos((current) => current.filter((video) => video.id !== report.videoId))
      setSelectedId((current) => current === report.videoId ? null : current)

      await loadStats(auth.sessionKey)
      setMessage('Видео и связанные жалобы удалены.')
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось удалить видео из жалобы'))
    } finally {
      setBusy(false)
    }
  }

  async function loadUsers(): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') return

    setBusy(true)
    setError('')

    try {
      const users = await getAdminUsers(auth.sessionKey) as AdminUser[]
      setAdminUsers(users)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось загрузить пользователей'))
    } finally {
      setBusy(false)
    }
  }

  async function updateUserRole(userId: number, role: Role): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') return
    const target = adminUsers.find(user => user.id === userId)
    if (!target || target.role === role) return
    if (!window.confirm(`Изменить роль ${target.username} на ${role}? Все сеансы этого пользователя завершатся.`)) return

    try {
      const updated = await updateUserRoleRequest(auth.sessionKey, userId, role) as AdminUser
      if (sessionKeyRef.current !== auth.sessionKey) return
      if (updated.id === auth.id) {
        logout()
        return
      }
      setAdminUsers((current) =>
          current.map((user) => (user.id === updated.id ? updated : user))
      )
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось изменить роль'))
    }
  }

  async function deleteUser(userId: number): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') return

    const ok = window.confirm('Удалить пользователя?')
    if (!ok) return

    try {
      const deletingSelf = adminUsers.find((user) => user.id === userId)?.username === auth.username
      await deleteUserRequest(auth.sessionKey, userId)
      if (deletingSelf) {
        sessionKeyRef.current = undefined
        logout()
        setMessage('Ваш аккаунт удалён.')
        return
      }

      setAdminUsers((current) => current.filter((user) => user.id !== userId))
      await loadStats(auth.sessionKey)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось удалить пользователя'))
    }
  }

  return {
    setAdminUsers, setAdminReports, loadReports, loadUsers, openReportedVideo,
    users: { userSearch, setUserSearch, filteredUsers, updateUserRole, deleteUser },
    reports: { adminReports, closeReport, openReportedVideo, restoreReportedVideo, deleteReportedVideo }
  }
}
