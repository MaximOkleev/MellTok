import { apiUrl } from '../api/client'
import { type VideoDto as Video } from '../api/video-api'

export function clip(text: string | null | undefined, size = 84): string {
  if (!text) return 'Без подписи'
  if (text.length <= size) return text
  const chars = Array.from(text)
  return chars.length > size ? chars.slice(0, Math.max(0, size - 1)).join('') + '…' : text
}

export function smartTitle(video: Video): string {
  const text = video.caption?.trim()
  if (text && text.length > 3) return clip(text, 54)
  return `Видео #${video.telegramMessageId ?? video.id}`
}

export function mediaUrl(source: string): string {
  return source ? apiUrl(source) : ''
}

export function canShare(video: Video) {
  return video.status==='ACTIVE' && video.processingStatus==='READY' && video.url.startsWith('/api/videos/')
}

export function caption(v: Video){
  return v.caption?.trim() || 'Видео №' + (v.telegramMessageId ?? v.id)
}
