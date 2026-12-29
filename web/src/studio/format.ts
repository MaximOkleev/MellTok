import type { TelegramImportResult, TopVideoStat } from './types'
import type { VideoDto } from '../api/video-api'

export function storageMessage(state: TelegramImportResult): string {
  switch (state.pauseReason) {
    case 'quota': return 'Загрузка превысит лимит библиотеки. Освободите место или увеличьте лимит.'
    case 'disk_reserve': return 'Загрузка затронет резерв свободного места на диске. Освободите место на диске.'
    default: return state.status === 'paused' ? 'Загрузка приостановлена. Проверьте доступное место.' : ''
  }
}

export function canResumeImport(state?: TelegramImportResult | null): boolean {
  return !!state && (state.status === 'paused' || (state.pausedJobs ?? 0) > 0)
}

const analysisErrors = new Map([
  ['MODEL_UNAVAILABLE', 'Ollama недоступна'],
  ['MODEL_MISSING', 'Модель не установлена'],
  ['MODEL_ERROR', 'Ошибка модели'],
  ['MODEL_OFFLINE', 'Модель отключена'],
  ['MEDIA_INVALID', 'Не удалось прочитать файл'],
  ['MEDIA_CHANGED', 'Файл заменён'],
  ['VIDEO_DELETED', 'Видео удалено'],
  ['MISSING_RESULT', 'Модель не вернула результат'],
  ['INVALID_RESPONSE', 'Неверный ответ модели'],
  ['FRAMES_UNAVAILABLE', 'Не удалось прочитать кадры'],
  ['CLIP_UNAVAILABLE', 'CLIP недоступен'],
  ['STORAGE_QUOTA', 'Для превью не хватает места в библиотеке'],
  ['STORAGE_DISK_RESERVE', 'Для превью нужно освободить место на диске'],
])

export function analysisError(code?: string | null) {
  return analysisErrors.get(code?.toUpperCase() || '') ?? 'Ошибка анализа'
}

export function videoAnalysisLabel(video: Pick<VideoDto, 'aiStatus' | 'aiError'>) {
  switch (video.aiStatus) {
    case 'PENDING': return 'Ожидает анализа'
    case 'RUNNING': return 'Идёт анализ'
    case 'READY': return 'Анализ завершён'
    case 'UNKNOWN': return 'ИИ не определил тему'
    case 'FAILED': return analysisError(video.aiError)
    default: return ''
  }
}

export function unknownShare(unknown: number, total: number) {
  return total ? (unknown / total).toLocaleString('ru-RU', { style: 'percent', maximumFractionDigits: 1 }) : '—'
}

export function formatStatDuration(value: number | null | undefined): string {
  if (value == null || !Number.isFinite(value)) return '—'
  const safeValue = Math.max(0, Math.round(value))
  const minutes = Math.floor(safeValue / 60)
  const seconds = safeValue % 60
  return `${minutes}:${String(seconds).padStart(2, '0')}`
}

export function formatAverage(value: number | null | undefined, digits = 1): string {
  if (value == null || !Number.isFinite(value)) return '—'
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
