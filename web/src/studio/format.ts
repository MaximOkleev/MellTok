import { type TopVideoStat } from './types'

export function formatStatDuration(value: number | null | undefined): string {
  if (value == null || Number.isNaN(value)) return '—'
  const safeValue = Math.max(0, Math.round(value))
  const minutes = Math.floor(safeValue / 60)
  const seconds = safeValue % 60
  return `${minutes}:${String(seconds).padStart(2, '0')}`
}

export function formatAverage(value: number | null | undefined, digits = 1): string {
  if (value == null || Number.isNaN(value)) return '—'
  return value.toFixed(digits)
}

export function formatBytes(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(value)) return '—'
  const units = ['Б', 'КБ', 'МБ', 'ГБ', 'ТБ']
  let size = Math.max(0, value)
  let unit = 0
  while (size >= 1024 && unit < units.length - 1) {
    size /= 1024
    unit += 1
  }
  return `${size.toFixed(unit === 0 ? 0 : 1)} ${units[unit]}`
}

export function topVideoMeta(video: TopVideoStat, mode: 'views' | 'likes' | 'rating' | 'favorites' | 'quality' | 'reports'): string {
  if (mode === 'views') return `${video.views} просмотров · ${video.likes} лайков`
  if (mode === 'likes') return `${video.likes} лайков · ${video.views} просмотров`
  if (mode === 'favorites') return `${video.favorites ?? 0} в избранном · рейтинг ${video.rating ?? 0}`
  if (mode === 'reports') return `${video.reports ?? 0} жалоб · рейтинг ${video.rating ?? 0}`
  if (mode === 'rating') return `рейтинг ${video.rating ?? 0} · качество ${formatAverage(video.qualityScore, 1)}`
  if (mode === 'quality') return `качество ${formatAverage(video.qualityScore, 1)} · ${video.views} просмотров`
  return `рейтинг ${video.rating ?? 0} · ${video.views} просмотров`
}
