export type ApiErrorPayload = {
  status?: number
  code?: string
  error?: string
  message?: string
  path?: string | null
  details?: Record<string, string> | null
}

export class ApiError extends Error {
  constructor(
    public status: number,
    public code: string,
    message: string,
    public details?: Record<string, string>
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

const GENERIC_BY_STATUS: Record<number, string> = {
  400: 'Проверьте введённые данные.',
  401: 'Сессия истекла. Войдите снова.',
  403: 'У вас нет прав для этого действия.',
  404: 'Страница или видео не найдены.',
  409: 'Конфликт данных. Обновите страницу и попробуйте ещё раз.',
  413: 'Файл превышает лимит загрузки.',
  429: 'Слишком много запросов. Подождите немного и попробуйте снова.',
  500: 'На сервере произошла ошибка. Попробуйте позже.'
}

const MESSAGE_BY_CODE: Record<string, string> = {
  AV_BLOCKED: 'Антивирус отклонил файл. Видео не сохранено.',
  AV_UNAVAILABLE: 'Антивирусная проверка недоступна или база устарела. Повторите после обновления.',
  RESOLUTION_LIMIT: 'Разрешение превышает допустимые 3840 × 2160 (или вертикальный аналог).',
  DURATION_LIMIT: 'Допускаются видео продолжительностью не более 10 минут.',
  INVALID_MEDIA: 'Не удалось полностью проверить и декодировать видео.',
  AVATAR_INVALID: 'Допускаются JPEG и PNG до 2 МиБ, не более 2048 × 2048 пикселей.',
  SCAN_FAILED: 'Проверка файла не завершена. Видео не сохранено.',
  SIZE_LIMIT: 'Максимальный размер файла — 500 МиБ.',
  QUEUE_FULL: 'Очередь заполнена. Дождитесь окончания проверки и добавьте файл снова.',
  SCAN_BUSY: 'Сканер занят другой загрузкой. Повторите позже.',
  STORAGE_QUOTA: 'Не хватает места в библиотеке. Освободите место или увеличьте лимит и повторите загрузку.',
  STORAGE_DISK_RESERVE: 'На диске должен остаться свободный резерв. Освободите место и повторите загрузку.',
  VALIDATION_ERROR: 'Проверьте введённые данные.',
  UNAUTHORIZED: 'Сессия истекла. Войдите снова.',
  FORBIDDEN: 'У вас нет прав для этого действия.',
  NOT_FOUND: 'Ничего не найдено.',
  VIDEO_NOT_FOUND: 'Видео не найдено или больше недоступно.',
  CONFLICT: 'Конфликт данных. Обновите страницу и попробуйте ещё раз.',
  TOO_MANY_REQUESTS: 'Слишком много запросов. Подождите немного и попробуйте снова.',
  UPSTREAM_ERROR: 'Внешний сервис временно недоступен.',
  INTERNAL_ERROR: 'На сервере произошла ошибка. Попробуйте позже.'
}

const TECHNICAL_MESSAGE_PATTERNS = [
  /\bexception\b/i,
  /\bat\s+[\w.$]+\(.*:\d+\)/i,
  /\bnullpointer\b/i,
  /\bstacktrace\b/i,
  /\.kt:\d+/i,
  /\.java:\d+/i
]

export function isApiError(error: unknown): error is ApiError {
  return error instanceof ApiError
}

export function isSessionExpiredError(error: unknown): boolean {
  return isApiError(error) && error.status === 401
}

export function userMessageForApiError(error: ApiError, fallback = 'Что-то пошло не так. Попробуйте ещё раз.'): string {
  if (error.status === 507) return MESSAGE_BY_CODE[error.code] ?? 'Не хватает места для загрузки. Проверьте хранилище в разделе «Система».'
  if (error.status >= 500) return GENERIC_BY_STATUS[500]
  if (error.code && MESSAGE_BY_CODE[error.code]) return MESSAGE_BY_CODE[error.code]
  if (GENERIC_BY_STATUS[error.status]) return GENERIC_BY_STATUS[error.status]
  if (error.message && !isTechnicalMessage(error.message)) return error.message
  return fallback
}

export function getUserErrorMessage(error: unknown, fallback = 'Что-то пошло не так. Попробуйте ещё раз.'): string {
  if (isApiError(error)) return userMessageForApiError(error, fallback)
  if (error instanceof DOMException && error.name === 'AbortError') return 'Запрос отменён.'
  if (error instanceof TypeError) return navigator.onLine ? 'Сервис временно недоступен.' : 'Соединение потеряно.'
  if (error instanceof Error && error.message && !isTechnicalMessage(error.message)) return error.message
  return fallback
}

export async function apiErrorFromResponse(response: Response): Promise<ApiError> {
  const text = await response.text()
  const payload = parseErrorPayload(text)
  const status = response.status
  const code = [payload.code, payload.error, response.statusText].find(value => typeof value === 'string' && value) || `HTTP_${status}`
  const message = typeof payload.message === 'string' && payload.message ? payload.message : response.statusText || `HTTP ${status}`
  const details = payload.details ?? undefined
  return new ApiError(status, code, message, details)
}

function parseErrorPayload(text: string): ApiErrorPayload {
  if (!text) return {}
  try {
    const parsed = JSON.parse(text) as ApiErrorPayload
    return parsed && typeof parsed === 'object' ? parsed : { message: text }
  } catch {
    return { message: text }
  }
}

function isTechnicalMessage(message: string): boolean {
  return TECHNICAL_MESSAGE_PATTERNS.some((pattern) => pattern.test(message))
}
