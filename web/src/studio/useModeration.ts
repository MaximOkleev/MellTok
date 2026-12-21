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
  authTokenRef: RefObject<string | undefined>
  logout: () => void
  loadStats: (token?: string) => Promise<void>
}

export function useModeration({
  auth, setVideos, setSelectedId, setBusy, setMessage, setError, adminActive, setAdminPreview,
  authTokenRef, logout, loadStats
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
    if (!auth?.token || auth.role !== 'ADMIN') return

    setBusy(true)
    setError('')

    try {
      const reports = await getVideoReports(auth.token)
      setAdminReports(Array.isArray(reports) ? reports : [])
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось загрузить жалобы'))
    } finally {
      setBusy(false)
    }
  }

  async function closeReport(reportId: number): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    try {
      await resolveVideoReport(reportId, auth.token, 'close')

      setAdminReports((current) => current.filter((report) => report.id !== reportId))
      await loadStats(auth.token)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось закрыть жалобу'))
    }
  }

  async function openReportedVideo(videoId: number): Promise<void> {

    setBusy(true)
    setError('')
    setMessage('')

    try {
      if (!auth?.token || auth.role !== 'ADMIN') return
      const video = await getAdminMediaVideo(auth.token, videoId)
      if(authTokenRef.current===auth.token && adminActive.current)setAdminPreview(video)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось открыть видео из жалобы'))
    } finally {
      setBusy(false)
    }
  }

  async function restoreReportedVideo(report: VideoReport): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return
    const ok = window.confirm(`Вернуть видео #${report.videoId} в публичную ленту и отклонить все открытые жалобы на него?`)
    if (!ok) return

    try {
      await restoreReportedVideoRequest(report.id, auth.token)
      setAdminReports((current) => current.filter((item) => item.videoId !== report.videoId))
      setVideos((current) => current.map((video) => video.id === report.videoId ? { ...video, status: 'ACTIVE' } : video))
      setMessage(`Видео #${report.videoId} возвращено в ленту.`)
      await loadStats(auth.token)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось вернуть видео в ленту'))
    }
  }

  async function deleteReportedVideo(report: VideoReport): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    const ok = window.confirm(`Удалить видео #${report.videoId} и закрыть жалобу?`)
    if (!ok) return

    setBusy(true)
    setError('')
    setMessage('')

    try {
      await deleteVideoRequest(auth.token, report.videoId)

      // Deletion removes all reports for this video on the backend.
      setAdminReports((current) => current.filter((item) => item.videoId !== report.videoId))
      setVideos((current) => current.filter((video) => video.id !== report.videoId))
      setSelectedId((current) => current === report.videoId ? null : current)

      await loadStats(auth.token)
      setMessage('Видео и связанные жалобы удалены.')
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось удалить видео из жалобы'))
    } finally {
      setBusy(false)
    }
  }

  async function loadUsers(): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    setBusy(true)
    setError('')

    try {
      const users = await getAdminUsers(auth.token) as AdminUser[]
      setAdminUsers(users)
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось загрузить пользователей'))
    } finally {
      setBusy(false)
    }
  }

  async function updateUserRole(userId: number, role: Role): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    try {
      const updated = await updateUserRoleRequest(auth.token, userId, role) as AdminUser
      setAdminUsers((current) =>
          current.map((user) => (user.id === updated.id ? updated : user))
      )
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось изменить роль'))
    }
  }

  async function deleteUser(userId: number): Promise<void> {
    if (!auth?.token || auth.role !== 'ADMIN') return

    const ok = window.confirm('Удалить пользователя?')
    if (!ok) return

    try {
      const deletingSelf = adminUsers.find((user) => user.id === userId)?.username === auth.username
      await deleteUserRequest(auth.token, userId)
      if (deletingSelf) {
        authTokenRef.current = undefined
        logout()
        setMessage('Ваш аккаунт удалён.')
        return
      }

      setAdminUsers((current) => current.filter((user) => user.id !== userId))
      await loadStats(auth.token)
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
