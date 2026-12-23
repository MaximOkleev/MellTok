import { getVideoAiJob } from '../api/admin-api'
import { type AiJobResult } from './types'

export async function waitForAiJob(sessionKey: string, initial: AiJobResult): Promise<AiJobResult> {
  let job = initial
  for (let attempt = 0; attempt < 180; attempt += 1) {
    if (job.status === 'READY') return job
    if (job.status === 'FAILED') throw new Error(job.error || 'AI-обработка завершилась с ошибкой')
    await new Promise(resolve => window.setTimeout(resolve, 1000))
    job = await getVideoAiJob<AiJobResult>(sessionKey, job.id)
  }
  throw new Error(`Задание ${job.id.slice(0, 8)} продолжает выполняться в фоне`)
}
