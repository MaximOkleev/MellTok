import { createQueue } from './event-queue'
import { personalApi } from './personal'
import { recordImpression } from './video-api'
import { readAuth } from './session'

export const events = createQueue(async (session, item) => {
  if (readAuth()?.sessionKey !== session) throw new Error('Session changed')
  if ('collectionId' in item) await personalApi(session).resume(item.collectionId, item.videoId)
  else await recordImpression(item.videoId, item.surface, session, item.sessionId, item.eventId)
})

type Exposure = {
  session: string, videoId: number,
  impressionId: string, impressionSurface?: string, impressionSession?: string
}
let active: Exposure | undefined

export function beginExposure(next: Exposure) {
  active = next
  return next
}

export function contextFor(session: string, videoId: number) {
  if (active?.session !== session || active.videoId !== videoId) return {}
  const { impressionId, impressionSurface, impressionSession } = active
  return { impressionId, impressionSurface, impressionSession }
}
