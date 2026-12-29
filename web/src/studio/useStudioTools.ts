import { useEffect, useState, type RefObject } from 'react'
import {
  analyzeVideosWithAi, enqueueUnprocessed, getSystemDiagnostics, getTelegramImporterHealth, retryAiFailures, runTelegramImport
} from '../api/admin-api'
import { getUserErrorMessage } from '../api/errors'
import { type VideoDto as Video } from '../api/video-api'
import { type AuthResponse as Auth } from '../api/auth-api'
import { type Setter } from '../app/types'
import { type SystemDiagnostics, type AiJobResult, type TelegramImportResult } from './types'
import type { RunAnalysis } from './jobs'

type Options = {
  auth: Auth | null
  sessionKeyRef: RefObject<string | undefined>
  runAnalysis: RunAnalysis
  setBusy: Setter<boolean>
  setMessage: Setter<string>
  setError: Setter<string>
  selectedVideos: number[]
  selectedVideo: Video | null
  loadStats: (sessionKey?: string) => Promise<void>
  loadLatestVideos: () => Promise<void>
}

export function useStudioTools({
  auth, sessionKeyRef, setBusy, setMessage, setError, selectedVideos, selectedVideo,
  loadStats, loadLatestVideos, runAnalysis
}: Options) {
  const [systemDiagnostics, setSystemDiagnostics] = useState<SystemDiagnostics | null>(null)

  const [telegramStatus, setTelegramStatus] = useState<TelegramImportResult | null>(null)
  const [telegramStatusText, setTelegramStatusText] = useState('')

  useEffect(() => {
    setTelegramStatus(null)
    setTelegramStatusText('')
    setSystemDiagnostics(null)
  }, [auth?.sessionKey])

  async function checkTelegramImporter(): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') {
      setError('Telegram-статус доступен только администратору.')
      return
    }

    setBusy(true)
    setError('')
    setMessage('')
    setTelegramStatusText('Проверяем доступность импорта…')

    try {
      const result = await getTelegramImporterHealth(auth.sessionKey) as TelegramImportResult
      if (sessionKeyRef.current !== auth.sessionKey) return
      setTelegramStatus(result)
      setTelegramStatusText(result.chatConfigured ? 'Подключение настроено.' : 'Укажите чат Telegram в настройках сервера.')
    } catch (err) {
      if (sessionKeyRef.current !== auth.sessionKey) return
      setTelegramStatus(null)
      const text = getUserErrorMessage(err, 'Не удалось проверить импорт.')
      setTelegramStatusText(text)
      setError(text)
    } finally {
      if (sessionKeyRef.current === auth.sessionKey) setBusy(false)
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
    setTelegramStatusText(mode === 'full' ? 'Синхронизируем библиотеку…' : 'Загружаем видео…')

    try {
      const result = await runTelegramImport(auth.sessionKey, { limit, mode }) as TelegramImportResult
      if (sessionKeyRef.current !== auth.sessionKey) return
      setTelegramStatus(result)
      if (result.status === 'busy') {
        setTelegramStatusText('Импорт уже выполняется. Дождитесь окончания текущей загрузки.')
        return
      }

      if (result.status === 'paused') {
        setTelegramStatusText('Импорт приостановлен. Уже загруженные видео доступны для просмотра.')
        const [health] = await Promise.all([
          getTelegramImporterHealth(auth.sessionKey).catch(() => null), loadStats(auth.sessionKey)
        ])
        if (health && sessionKeyRef.current === auth.sessionKey) setTelegramStatus({ ...health, ...result })
        return
      }

      await loadLatestVideos()
      await loadStats(auth.sessionKey)
      if (sessionKeyRef.current !== auth.sessionKey) return

      const summary = `Импорт завершён: скачано ${result.downloaded ?? 0}, добавлено ${result.registered ?? 0}, пропущено ${result.skipped ?? 0}, ошибок ${result.errors ?? 0}`
      setTelegramStatusText(summary)
      setMessage(summary)
    } catch (err) {
      if (sessionKeyRef.current !== auth.sessionKey) return
      const text = getUserErrorMessage(err, 'Импорт не удался')
      setTelegramStatusText(text)
      setError(text)
    } finally {
      if (sessionKeyRef.current === auth.sessionKey) setBusy(false)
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

    await runAnalysis(sessionKey => analyzeVideosWithAi<AiJobResult>(sessionKey, uniqueIds), 'selection')
  }

  async function analyzeSelectedVideos(): Promise<void> {
    const ids = selectedVideos.length > 0
        ? selectedVideos
        : selectedVideo
            ? [selectedVideo.id]
            : []

    await runAiAnalyze(ids)
  }

  async function retryFailedVideos(): Promise<void> {
    await runAnalysis(sessionKey => retryAiFailures<AiJobResult>(sessionKey), 'retry')
  }

  async function queueUnprocessed(): Promise<void> {
    await runAnalysis(sessionKey => enqueueUnprocessed<AiJobResult>(sessionKey), 'unprocessed')
  }

  async function loadSystemDiagnostics(): Promise<void> {
    if (!auth?.sessionKey || auth.role !== 'ADMIN') return
    setBusy(true)
    setError('')
    try {
      const state = await getSystemDiagnostics<SystemDiagnostics>(auth.sessionKey)
      if (sessionKeyRef.current === auth.sessionKey) setSystemDiagnostics(state)
    } catch (err) {
      if (sessionKeyRef.current !== auth.sessionKey) return
      setError(getUserErrorMessage(err, 'Не удалось загрузить диагностику'))
    } finally {
      if (sessionKeyRef.current === auth.sessionKey) setBusy(false)
    }
  }

  return {
    loadSystemDiagnostics,
    system: { systemDiagnostics, loadSystemDiagnostics },
    telegram: { telegramStatus, telegramStatusText, checkTelegramImporter, importTelegram },
    ai: {
      selectedVideos, selectedVideo, analyzeSelectedVideos, retryFailedVideos, queueUnprocessed
    }
  }
}
