import { useState } from 'react'
import {
  analyzeVideosWithAi, getSystemDiagnostics, getTelegramImporterHealth, runTelegramImport
} from '../api/admin-api'
import { getUserErrorMessage } from '../api/errors'
import { type VideoDto as Video } from '../api/video-api'
import { type AuthResponse as Auth } from '../api/auth-api'
import { type Setter } from '../app/types'
import { type SystemDiagnostics, type AiJobResult, type TelegramImportResult } from './types'
import { waitForAiJob } from './jobs'

type Options = {
  auth: Auth | null
  videos: Video[]
  setVideos: Setter<Video[]>
  setBusy: Setter<boolean>
  setMessage: Setter<string>
  setError: Setter<string>
  selectedVideos: number[]
  selectedVideo: Video | null
  loadStats: (sessionKey?: string) => Promise<void>
  loadLatestVideos: () => Promise<void>
}

export function useStudioTools({
  auth, videos, setVideos, setBusy, setMessage, setError, selectedVideos, selectedVideo,
  loadStats, loadLatestVideos
}: Options) {
  const [systemDiagnostics, setSystemDiagnostics] = useState<SystemDiagnostics | null>(null)

  const [aiStatus, setAiStatus] = useState('')
  const [aiLastUpdated, setAiLastUpdated] = useState(0)
  const [telegramStatus, setTelegramStatus] = useState<TelegramImportResult | null>(null)
  const [telegramStatusText, setTelegramStatusText] = useState('')

  async function checkTelegramImporter(): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') {
      setError('Telegram-статус доступен только администратору.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('')
    setTelegramStatusText('Проверяю importer...')

    try {
      const result = await getTelegramImporterHealth(auth.sessionKey) as TelegramImportResult
      setTelegramStatus(result)
      setTelegramStatusText(result.chatConfigured ? 'Importer работает, чат настроен.' : 'Importer работает, но чат не настроен.')
    } catch (err) {
      const text = getUserErrorMessage(err, 'Не удалось проверить importer')
      setTelegramStatusText(text)
      setError(text)
    } finally {
      setBusy(false)
    }
  }

  async function importTelegram(limit = 20, mode: 'incremental' | 'full' = 'incremental'): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') {
      setError('Импорт доступен только администратору.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('')
    setTelegramStatusText(`Запускаю импорт: ${mode}, limit=${limit}...`)

    try {
      const result = await runTelegramImport(auth.sessionKey, { limit, mode }) as TelegramImportResult
      setTelegramStatus(result)
      if (result.status === 'busy') {
        setTelegramStatusText('Импорт уже выполняется. Дождитесь окончания текущей загрузки.')
        return
      }

      await loadLatestVideos()
      await loadStats(auth.sessionKey)

      const summary = `Импорт завершён: скачано ${result.downloaded ?? 0}, добавлено ${result.registered ?? 0}, пропущено ${result.skipped ?? 0}, ошибок ${result.errors ?? 0}`
      setTelegramStatusText(summary)
      setMessage(summary)
    } catch (err) {
      const text = getUserErrorMessage(err, 'Импорт не удался')
      setTelegramStatusText(text)
      setError(text)
    } finally {
      setBusy(false)
    }
  }

  async function runAiAnalyze(ids: number[]): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') {
      setError('AI-анализ доступен только администратору.')
      return
    }

    const uniqueIds = Array.from(new Set(ids)).filter((id) => Number.isFinite(id))

    if (uniqueIds.length === 0) {
      setError('Нет видео для анализа.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('')
    setAiStatus(`AI анализирует видео: ${uniqueIds.length}...`)
    setAiLastUpdated(0)

    try {
      const queued = await analyzeVideosWithAi<AiJobResult>(auth.sessionKey, uniqueIds)
      setAiStatus(`Задание ${queued.id.slice(0, 8)} поставлено в очередь...`)
      const result = await waitForAiJob(auth.sessionKey, queued)
      const updatedVideos = Array.isArray(result.videos) ? result.videos : []

      if (updatedVideos.length > 0) {
        const updatedMap = new Map(updatedVideos.map((video) => [video.id, video]))

        setVideos((current) =>
            current.map((video) =>
                updatedMap.has(video.id)
                    ? { ...video, ...updatedMap.get(video.id)! }
                    : video
            )
        )
      }

      const updatedCount = result.updated ?? updatedVideos.length
      setAiLastUpdated(updatedCount)
      setAiStatus(`Готово. Обновлено видео: ${updatedCount}`)
      setMessage(`AI-анализ завершён. Обновлено: ${updatedCount}`)
      await loadStats(auth.sessionKey)
    } catch (err) {
      const text = getUserErrorMessage(err, 'AI-анализ не удался')
      setAiStatus(text)
      setError(text)
    } finally {
      setBusy(false)
    }
  }

  async function analyzeSelectedVideos(): Promise<void> {
    const ids = selectedVideos.length > 0
        ? selectedVideos
        : selectedVideo
            ? [selectedVideo.id]
            : []

    await runAiAnalyze(ids)
  }

  async function analyzeVisibleVideos(): Promise<void> {
    await runAiAnalyze(videos.map((video) => video.id))
  }

  async function loadSystemDiagnostics(): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') return
    setBusy(true)
    setError('')
    try {
      setSystemDiagnostics(await getSystemDiagnostics<SystemDiagnostics>(auth.sessionKey))
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось загрузить диагностику'))
    } finally {
      setBusy(false)
    }
  }

  return {
    loadSystemDiagnostics,
    system: { systemDiagnostics, loadSystemDiagnostics },
    telegram: { telegramStatus, telegramStatusText, checkTelegramImporter, importTelegram },
    ai: {
      videos, selectedVideos, aiStatus, aiLastUpdated, selectedVideo, analyzeSelectedVideos,
      analyzeVisibleVideos
    }
  }
}
