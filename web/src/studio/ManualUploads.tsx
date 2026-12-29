import { useEffect, useRef, useState } from 'react'
import { apiClient } from '../api/client'
import { uploadVideo } from '../api/admin-api'
import { ApiError, getUserErrorMessage } from '../api/errors'

type Ticket = {
  id: string
  requestId: string
  name: string
  size: number
  status: string
  error?: string | null
  videoId?: number | null
}
type UploadList = { enabled: boolean; items: Ticket[] }
type Selected = { file: File; requestId: string; caption: string; error?: string }
const endpoint = '/api/admin/videos/upload-queue'
const labels: Record<string, string> = {
  QUEUED: 'В очереди', SCANNING: 'Проверяется', QUARANTINED: 'В карантине',
  ACTIVE: 'Опубликовано', HIDDEN: 'Скрыто', DELETED: 'Удалено', FAILED: 'Отклонено'
}
function newRequestId(): string {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID()
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 15) | 64
  bytes[8] = (bytes[8] & 63) | 128
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('')
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-')
}
const sizeLabel = (size: number) => `${(size / 1024 / 1024).toFixed(1)} МиБ`

export function ManualUploads({ sessionKey, busy, review }: {
  sessionKey: string
  busy: boolean
  review: (id: number) => Promise<void>
}) {
  const [queue, setQueue] = useState<UploadList | null>(null)
  const [local, setLocal] = useState<Ticket[]>([])
  const [selected, setSelected] = useState<Selected[]>([])
  const [caption, setCaption] = useState('')
  const [submitting, setSubmitting] = useState(false)
  const [message, setMessage] = useState('')
  const [pollError, setPollError] = useState('')
  const active = useRef(false)
  const sending = useRef(false)
  const inputRef = useRef<HTMLInputElement>(null)
  const uploadAbort = useRef<AbortController | null>(null)

  async function refresh(signal?: AbortSignal) {
    const next: UploadList = await apiClient.getManualUploads({}, { sessionKey, signal })
    if (active.current && !signal?.aborted) {
      setQueue(next)
      setPollError('')
    }
  }

  useEffect(() => {
    active.current = true
    let cancelled = false
    let timer: ReturnType<typeof setTimeout> | undefined
    const controller = new AbortController()
    async function poll() {
      try {
        await refresh(controller.signal)
      } catch (error) {
        if (!cancelled) setPollError(getUserErrorMessage(error, 'Не удалось получить очередь.'))
      } finally {
        if (!cancelled) timer = setTimeout(poll, 3000)
      }
    }
    void poll()
    return () => {
      cancelled = true
      active.current = false
      controller.abort()
      uploadAbort.current?.abort()
      if (timer !== undefined) clearTimeout(timer)
    }
  }, [sessionKey])

  function selectFiles(files: FileList | null) {
    if (!files) return
    const items = Array.from(files)
    if (items.length > 10 || items.some(file => file.size < 1 || file.size > 524288000)
        || items.reduce((sum, file) => sum + file.size, 0) > 2147483648) {
      setMessage('Выберите до 10 файлов, не более 500 МиБ каждый и 2 ГиБ суммарно.')
      setSelected([])
      if (inputRef.current) inputRef.current.value = ''
      return
    }
    setMessage('')
    setSelected(items.map(file => ({ file, requestId: newRequestId(), caption: '' })))
  }

  async function submit() {
    if (sending.current || !queue || selected.length === 0) return
    sending.current = true
    setSubmitting(true)
    setMessage('')
    const controller = new AbortController()
    uploadAbort.current = controller
    // Freeze the description and request ID so a lost response can be retried idempotently.
    const batch = selected.map(item => ({ ...item, caption: item.error ? item.caption : caption.trim() }))
    const remaining: Selected[] = []
    let accepted = 0
    try {
      for (const item of batch) {
        if (!active.current || controller.signal.aborted) break
        try {
          if (queue.enabled) {
            const form = new FormData()
            form.append('requestId', item.requestId)
            form.append('file', item.file)
            if (item.caption) form.append('caption', item.caption)
            await apiClient.request<Ticket>('POST', endpoint, {
              sessionKey, body: form, signal: controller.signal
            })
          } else {
            // The local non-isolated profile retains its existing synchronous validation.
            const uploaded = await uploadVideo(sessionKey, item.file, { caption: item.caption })
            if (active.current) setLocal(items => [{
              id: item.requestId, requestId: item.requestId, name: item.file.name,
              size: item.file.size, status: uploaded.status ?? 'QUARANTINED', videoId: uploaded.id
            }, ...items])
          }
          accepted++
        } catch (error) {
          if (controller.signal.aborted) break
          remaining.push({ ...item, error: getUserErrorMessage(error, 'Не удалось отправить файл.') })
          if (error instanceof ApiError && (error.status === 401 || error.status === 403)) break
        }
      }
      if (active.current && !controller.signal.aborted) {
        const attempted = accepted + remaining.length
        setSelected([...remaining, ...batch.slice(attempted)])
        setMessage(accepted ? `Принято файлов: ${accepted}. Публикация только после проверки.` : 'Файлы не приняты. Проверьте сообщения ниже.')
        if (inputRef.current) inputRef.current.value = ''
        if (!remaining.length && attempted === batch.length) setCaption('')
      }
    } finally {
      sending.current = false
      if (active.current && !controller.signal.aborted) setSubmitting(false)
      if (active.current && !controller.signal.aborted) {
        try { await refresh(controller.signal) } catch { /* polling will retry */ }
      }
    }
  }

  const tickets = queue?.enabled ? queue.items : local
  return (
    <section className="upload-panel" aria-label="Ручная загрузка видео">
      <div className="upload-panel-head">
        <div><strong>Ручная загрузка</strong><span>Видео проверяются по очереди перед публикацией</span></div>
        <small>До 500 МиБ на файл</small>
      </div>
      <div className="upload-panel-body">
        <label className={`upload-picker ${selected.length ? 'has-file' : ''}`}>
          <input ref={inputRef} className="upload-native-input" type="file" multiple
            accept=".mp4,.mov,.webm,.mkv,.avi,.m4v" disabled={submitting}
            onChange={event => selectFiles(event.target.files)} aria-label="Выберите видео" />
          <span className="upload-picker-icon" aria-hidden="true">+</span>
          <span className="upload-picker-copy">
            <strong>{selected.length ? `Выбрано файлов: ${selected.length}` : 'Выберите видео'}</strong>
            <small>MP4, MOV, WebM, MKV, AVI или M4V</small>
          </span>
          <span className="upload-picker-button">Выбрать</span>
        </label>
        <input className="upload-caption-input" value={caption} maxLength={2000}
          disabled={submitting || selected.some(item => item.error)}
          onChange={event => setCaption(event.target.value)} placeholder="Название или описание видео" />
        <button className="btn btn-primary upload-submit" type="button" onClick={() => void submit()}
          disabled={busy || submitting || !queue || selected.length === 0}>
          {submitting ? 'Отправляем…' : selected.some(item => item.error) ? 'Повторить отправку' : queue?.enabled ? 'Добавить в очередь' : 'Загрузить'}
        </button>
      </div>
      {selected.length > 0 && <ul className="manual-upload-list" aria-label="Выбранные файлы">
        {selected.map(item => <li key={item.requestId}>{item.file.name} · {sizeLabel(item.file.size)}
          {item.error && <p className="storage-pause" role="alert">{item.error}</p>}
        </li>)}
      </ul>}
      {message && <p role="status">{message}</p>}
      {pollError && <p className="storage-pause" role="alert">{pollError}</p>}
      {queue?.enabled === false && <p>Локальный режим: файлы проверяются последовательно в текущем сеансе.</p>}
      {tickets && tickets.length > 0 && (
        <div aria-label="Статус загрузок">
          <h3>Мои загрузки</h3>
          <ul className="manual-upload-list">
            {tickets.map(item => <li key={item.id}>
              <strong>{item.name}</strong> · {sizeLabel(item.size)} · {labels[item.status] ?? item.status}
              {item.error && <p className="storage-pause" role="alert">{getUserErrorMessage(new ApiError(400, item.error, 'Проверка не завершена.'))}</p>}
              {item.status === 'QUARANTINED' && item.videoId != null &&
                <button className="btn btn-secondary" type="button" disabled={busy}
                  onClick={() => void review(item.videoId!)}>Проверить видео</button>}
            </li>)}
          </ul>
        </div>
      )}
    </section>
  )
}
