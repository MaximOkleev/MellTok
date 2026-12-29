import { getVideoAiJob } from '../api/admin-api'
import type { VideoDto } from '../api/video-api'
import { analysisError } from './format'
import { type AiJobResult } from './types'

export type RunAnalysis = (enqueue: (sessionKey: string) => Promise<AiJobResult | AiJobResult[]>) => Promise<void>

export async function waitForAiJob(sessionKey: string, initial: AiJobResult, isCurrent: () => boolean) {
  let job = initial
  for (let attempt = 0; isCurrent(); attempt += 1) {
    // FAILED can still contain successful labels and regenerated previews.
    if (job.status === 'READY' || job.status === 'FAILED') return job
    if (attempt === 180) throw new Error(`Задание ${job.id.slice(0, 8)} продолжает выполняться в фоне`)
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
