import { useEffect, useState } from 'react'
import { Laptop, Pause, Play, RefreshCw } from 'lucide-react'
import { getAiDiagnostics, getAiQueue, setAiQueuePaused, type AiDiagnostics, type AiQueue } from '../api/admin-api'
import { analysisError, unknownShare } from './format'
import { queueTitle, requiresConfirmation } from './jobs'
import { type StudioModel } from './useStudio'

function LaptopStatus({ queue }: { queue: AiQueue }) {
  const available = queue.modelAvailable
  return <div className="ai-laptop">
    <Laptop size={19} aria-hidden="true"/>
    <strong>Ноутбук</strong>
    <span className={queue.online ? 'analysis-ok' : ''}>{queue.online ? 'На связи' : 'Нет связи'}</span>
    <span>{queue.lastSeenAt ? 'Последний сигнал ' + new Date(queue.lastSeenAt).toLocaleString('ru-RU') : 'Ещё не подключался'}</span>
    <span>Версия {queue.workerVersion ?? '—'}</span>
    <span>{available == null ? 'Модель не проверена' : queue.online
      ? available ? 'Модель доступна' : 'Модель недоступна'
      : available ? 'При проверке модель была доступна' : 'При проверке модель была недоступна'}</span>
  </div>
}

function QueuePanel({ queue: q, change, disabled }: { queue: AiQueue; change: () => void; disabled: boolean }) {
  const active = q.waiting + q.running > 0
  return <section className="content-block queue-panel" aria-label="Очередь анализа">
    <div className="queue-row">
      <h3 role="status">{queueTitle(q)}</h3>
      {(active || q.paused) && <button className="soft" type="button" disabled={disabled} onClick={change}>
        {q.paused ? <Play size={16}/> : <Pause size={16}/>}
        {q.paused ? 'Возобновить очередь' : 'Приостановить очередь'}
      </button>}
    </div>
    {q.batchTotal > 0 && <div>
      <div className="queue-row">
        <span>{active ? 'Текущая партия' : 'Последняя партия'}</span>
        <strong>{q.batchDone} / {q.batchTotal}</strong>
      </div>
      <progress aria-label="Прогресс партии" value={q.batchDone} max={q.batchTotal}/>
    </div>}
    <div className="queue-totals">
      <span>В очереди <strong>{q.waiting}</strong></span>
      <span>В обработке <strong>{q.running}</strong></span>
      {q.lastError && <span className="analysis-failed">{analysisError(q.lastError)} · {q.lastError}</span>}
    </div>
    <LaptopStatus queue={q}/>
    {q.paused ? <p>Новые задания не выдаются. Текущая работа завершится. После возобновления запустите обработчик на ноутбуке, если он остановился.</p>
      : active && <p>Очередь сохранена на сервере. Страницу можно закрыть.</p>}
  </section>
}

export function AnalysisTab({
  busy, selectedVideos, aiStatus, selectedVideo, analyzeSelectedVideos,
  retryFailedVideos, queueUnprocessed, sessionKey
}: StudioModel['ai']) {
  const [data, setData] = useState<AiDiagnostics | null>(null)
  const [queue, setQueue] = useState<AiQueue | null>(null)
  const [refresh, setRefresh] = useState(0)
  const [loading, setLoading] = useState(false)
  const [failed, setFailed] = useState(false)
  const [changing, setChanging] = useState(false)
  const [warning, setWarning] = useState('')
  const [probeFailed, setProbeFailed] = useState(false)
  const active = !!queue && queue.waiting + queue.running > 0

  useEffect(() => {
    if (!sessionKey) return
    const controller = new AbortController()
    const { signal } = controller
    let timer: number
    async function poll(key: string) {
      try {
        const result = await getAiQueue(key, signal)
        if (!signal.aborted) {
          setQueue(result)
          setFailed(false)
        }
      } catch {
        if (!signal.aborted) setFailed(true)
      } finally {
        if (!signal.aborted) timer = window.setTimeout(() => void poll(key), 3000)
      }
    }
    void poll(sessionKey)
    return () => { controller.abort(); window.clearTimeout(timer) }
  }, [sessionKey, refresh, busy, changing, aiStatus])

  useEffect(() => {
    if (!sessionKey) return
    const controller = new AbortController()
    setLoading(true)
    getAiDiagnostics(sessionKey, controller.signal)
      .then(result => { if (!controller.signal.aborted) { setData(result); setProbeFailed(false) } })
      .catch(() => { if (!controller.signal.aborted) setProbeFailed(true) })
      .finally(() => { if (!controller.signal.aborted) setLoading(false) })
    return () => controller.abort()
  }, [sessionKey, refresh, active])

  async function changePause() {
    if (!sessionKey || !queue || changing) return
    setChanging(true)
    setWarning('')
    try {
      await setAiQueuePaused(sessionKey, !queue.paused)
    } catch {
      setWarning('Не удалось изменить состояние очереди. Обновите данные и повторите попытку.')
    } finally {
      setChanging(false)
    }
  }

  function submit(count: number, action: () => Promise<void>) {
    if (requiresConfirmation(count) && !window.confirm(`Поставить в очередь ${count} видео? Ручные правки сохранятся.`)) return
    void action()
  }

  const count = selectedVideos.length || (selectedVideo ? 1 : 0)
  const blocked = busy || changing || failed || !queue
  return <div className="content-tab-panel ai-diagnostics">
    <div className="catalog-head">
      <h2>ИИ по запросу</h2>
      <button className="soft" type="button" onClick={() => { setWarning(''); setRefresh(n => n + 1) }} disabled={loading}>
        <RefreshCw size={16}/>Обновить
      </button>
    </div>
    {warning && <p role="alert">{warning}</p>}
    {failed ? <p role="alert">Нет свежих данных об очереди. Повторяем подключение…</p>
      : !queue && <p role="status">Загружаем очередь…</p>}
    {queue && <QueuePanel queue={queue} disabled={changing || failed} change={() => void changePause()}/>}
    {queue && <section className="analysis-summary" aria-label="Видео в каталоге">
      <div className="content-block"><span>Не обработано</span><strong>{queue.unprocessed}</strong><span>Можно добавить в очередь</span></div>
      <div className="content-block"><span>Обработано</span><strong>{queue.ready + queue.unknown}</strong><span>Тема определена — {queue.ready}</span></div>
      <div className="content-block"><span>ИИ не определил тему</span><strong>{queue.unknown}</strong><span>Предыдущие метки сохранены</span></div>
      <div className="content-block"><span>Ошибки анализа</span><strong className={queue.modelFailures + queue.fileFailures + queue.otherFailures ? 'analysis-failed' : ''}>
        {queue.modelFailures + queue.fileFailures + queue.otherFailures}</strong>
        <span>Модель — {queue.modelFailures} · Файлы — {queue.fileFailures}{queue.otherFailures > 0 && ` · Прочие — ${queue.otherFailures}`}</span></div>
    </section>}
    <section className="content-block analysis-controls">
      <h3>Разметка видео</h3>
      <div className="ai-actions-grid">
        <button className="btn btn-primary" type="button" onClick={() => submit(queue?.unprocessed ?? 0, queueUnprocessed)}
          disabled={blocked || !queue?.unprocessed}>Поставить в очередь все необработанные{queue && ` (${queue.unprocessed})`}</button>
        <button className="btn btn-secondary" type="button" onClick={() => submit(count, analyzeSelectedVideos)} disabled={busy || !count}>
          {selectedVideos.length ? `Анализ выбранных (${count})` : 'Анализ текущего видео'}
        </button>
        <button className="btn btn-secondary" type="button" onClick={() => submit(queue?.retryable ?? 0, retryFailedVideos)}
          disabled={blocked || !queue?.retryable}>Повторить после сбоя ИИ{queue && ` (${queue.retryable})`}</button>
      </div>
      {aiStatus && <p role="status">{aiStatus}</p>}
      <p>Очередь охватывает весь каталог. Повтор пропускает ошибки файлов и хранилища. Ручные правки сохранятся. Выбрать видео можно в «Редакторе».</p>
    </section>
    {probeFailed ? <p role="alert">Не удалось обновить диагностику моделей.</p> : data &&
      <details className="content-block ai-details">
        <summary>Диагностика сервера и индекса</summary>
        <p>Ollama на сервере · {data.model || 'Нет данных'} · {data.available ? 'Доступна' : analysisError(data.error)}</p>
        <p>В индексе CLIP · {data.clipReady ? `${data.indexed} из ${data.total}` : 'Недоступен'}
          {data.errors > 0 && ` · Ошибок — ${data.errors}`}
          {data.lastSyncAt && ` · Синхронизация ${new Date(data.lastSyncAt * 1000).toLocaleString('ru-RU')}`}</p>
        <p>Без темы в каталоге · {data.unknown} из {data.totalVideos} ({unknownShare(data.unknown, data.totalVideos)})</p>
      </details>}
  </div>
}
