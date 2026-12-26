import { useEffect, useState } from 'react'
import { RefreshCw } from 'lucide-react'
import { getAiDiagnostics, type AiDiagnostics } from '../api/admin-api'
import { analysisError, unknownShare } from './format'
import { type StudioModel } from './useStudio'

function Diagnostics({ sessionKey, busy }: { sessionKey: string; busy: boolean }) {
  const [data, setData] = useState<AiDiagnostics | null>(null)
  const [refresh, setRefresh] = useState(0)
  const [loading, setLoading] = useState(false)
  const [failed, setFailed] = useState(false)

  useEffect(() => {
    const controller = new AbortController()
    setLoading(true)
    setFailed(false)
    getAiDiagnostics(sessionKey, controller.signal)
      .then(result => { if (!controller.signal.aborted) setData(result) })
      .catch(() => { if (!controller.signal.aborted) setFailed(true) })
      .finally(() => { if (!controller.signal.aborted) setLoading(false) })
    return () => controller.abort()
  }, [sessionKey, refresh, busy])

  return <section className="ai-diagnostics" aria-label="Диагностика ИИ">
    <div className="catalog-head">
      <h2>Разметка видео</h2>
      <button className="soft" type="button" onClick={() => setRefresh(n => n + 1)} disabled={loading}>
        <RefreshCw size={16}/>Обновить
      </button>
    </div>
    {failed ? <p role="alert">Не удалось загрузить диагностику. Повторите проверку.</p>
      : !data ? <p role="status">Проверяем модели и каталог…</p>
      : <div className="analysis-summary" aria-busy={loading}>
          <div className="content-block">
            <span>Модель Ollama</span>
            <strong>{data.model || 'Нет данных'}</strong>
            <span className={data.available ? 'analysis-ok' : 'analysis-failed'}>
              {data.available ? 'Доступна' : analysisError(data.error || 'MODEL_UNAVAILABLE')}
            </span>
          </div>
          <div className="content-block">
            <span>В индексе CLIP</span>
            <strong>{data.clipReady ? `${data.indexed} из ${data.total}` : 'Недоступен'}</strong>
            {data.errors > 0 && <span className="analysis-failed">Ошибок индексации — {data.errors}</span>}
            <span>{data.lastSyncAt
              ? 'Синхронизация ' + new Date(data.lastSyncAt * 1000).toLocaleString('ru-RU')
              : 'Нет данных о синхронизации'}</span>
          </div>
          <div className="content-block">
            <span>Без определённой темы</span>
            <strong>{unknownShare(data.unknown, data.totalVideos)}</strong>
            <span>{data.unknown} из {data.totalVideos} видео</span>
          </div>
          <div className="content-block">
            <span>Сейчас в анализе</span>
            <strong>{data.running}</strong>
            <span className={data.failed ? 'analysis-failed' : undefined}>Ошибок анализа — {data.failed}</span>
          </div>
        </div>}
  </section>
}

export function AnalysisTab({
  videos, busy, selectedVideos, aiStatus, selectedVideo, analyzeSelectedVideos,
  analyzeVisibleVideos, sessionKey
}: StudioModel['ai']) {
  const count = selectedVideos.length || (selectedVideo ? 1 : 0)
  return <div className="content-tab-panel">
    {sessionKey && <Diagnostics key={sessionKey} sessionKey={sessionKey} busy={busy}/>}
    <section className="content-block analysis-controls">
      <h3>Повторный анализ</h3>
      <p>ИИ уточнит категории и теги. Ручные правки сохранятся, а видео останутся доступны для просмотра.</p>
      <div className="ai-actions-grid">
        <button className="btn btn-primary" type="button" onClick={() => void analyzeSelectedVideos()} disabled={busy || !count}>
          {selectedVideos.length ? `Анализ выбранных (${count})` : 'Анализ текущего видео'}
        </button>
        <button className="btn btn-secondary" type="button" onClick={() => void analyzeVisibleVideos()} disabled={busy || !videos.length}>
          Анализ страницы ({videos.length})
        </button>
      </div>
      {aiStatus && <p role="status">{aiStatus}</p>}
      <p>Чтобы выбрать несколько видео, отметьте их в разделе «Редактор».</p>
    </section>
  </div>
}
