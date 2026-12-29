import { getVideoAiJob } from '../api/admin-api'
import type { VideoDto } from '../api/video-api'
import { analysisError } from './format'
import { type AiJobResult } from './types'

export type RunAnalysis = (enqueue: (sessionKey: string) => Promise<AiJobResult | AiJobResult[]>,
  action?: 'unprocessed' | 'retry' | 'selection') => Promise<void>

export function queueTitle(state: Pick<import('../api/admin-api').AiQueue, 'paused' | 'running' | 'waiting' | 'batchTotal'>) {
  if (state.paused) return state.running ? 'Пауза после текущей работы' : 'Очередь на паузе'
  if (state.running) return 'Идёт анализ'
  if (state.waiting) return 'Ожидает исполнителя'
  return state.batchTotal ? 'Обработка завершена' : 'Очередь пуста'
}

export const requiresConfirmation = (count: number) => count >= 20

export const isTerminalAiJob = (job: AiJobResult) => job.status === 'READY' || job.status === 'FAILED'

export function aiJobProgress(job: AiJobResult) {
  const title = job.status === 'QUEUED' ? 'Ожидает исполнителя' : 'Обработка в процессе'
  return `${title} · задание ${job.id.slice(0, 8)} · тем определено: ${job.updated}`
}

export async function waitForAiJob(sessionKey: string, initial: AiJobResult, isCurrent: () => boolean,
  onProgress: (job: AiJobResult) => void = () => {}, maxPolls = 180) {
  let job = initial
  for (let attempt = 0; isCurrent(); attempt += 1) {
    // FAILED can still contain successful labels and regenerated previews.
    if (isTerminalAiJob(job)) return job
    onProgress(job)
    if (attempt >= maxPolls) return job
    await new Promise(resolve => window.setTimeout(resolve, 1000))
    if (!isCurrent()) return
    job = await getVideoAiJob<AiJobResult>(sessionKey, job.id)
  }
}

export function combineAnalysisJobs(results: AiJobResult[]): AiJobResult {
  const firstFailure = results.find(job => job.status === 'FAILED')
  return {
    ...(firstFailure ?? results[0]),
    updated: results.reduce((sum, job) => sum + job.updated, 0),
    videos: results.flatMap(job => job.videos ?? [])
  }
}

export function analysisResult(job: AiJobResult) {
  const rows = job.videos ?? []
  const byId = new Map(rows.map(video => [video.id, video]))
  const failed = rows.filter(video => video.aiStatus === 'FAILED')
  const unknown = rows.filter(video => video.aiStatus === 'UNKNOWN').length
  const hasErrors = job.status === 'FAILED' || failed.length > 0
  const reason = analysisError(failed[0]?.aiError || job.error)
  let summary = `Тема определена — ${job.updated}. Без точной темы — ${unknown}.`
  if (failed.length) summary += ` Ошибок — ${failed.length}. ${reason}.`
  else if (hasErrors) summary += ` ${reason}.`
  else if (unknown) summary += 'Предыдущие метки сохранены.'
  return {
    hasErrors, summary,
    merge: (current: VideoDto[]) => current.map(video => {
      const result = byId.get(video.id)
      return result ? { ...video, ...result } : video
    })
  }
}
