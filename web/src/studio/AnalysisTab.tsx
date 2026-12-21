import { type StudioModel } from './useStudio'

export function AnalysisTab({
  videos, busy, selectedVideos, aiStatus, aiLastUpdated, selectedVideo, analyzeSelectedVideos,
  analyzeVisibleVideos
}: StudioModel['ai']) {
  return (
    <div className="content-tab-panel">
      <div className="ai-center-card ai-live-card">
        <div>
          <strong>AI-анализ видео</strong>
          <span>
      Анализирует превью уже загруженных видео и обновляет название, категорию и теги.
    </span>
        </div>

        <div className="ai-stats-row">
          <div>
            <span>Видео в ленте</span>
            <strong>{videos.length}</strong>
          </div>

          <div>
            <span>Выбрано</span>
            <strong>{selectedVideos.length}</strong>
          </div>

          <div>
            <span>Обновлено последним запуском</span>
            <strong>{aiLastUpdated}</strong>
          </div>
        </div>

        <div className="ai-actions-grid">
          <button
              className="btn btn-secondary"
              type="button"
              onClick={() => void analyzeSelectedVideos()}
              disabled={busy || (!selectedVideo && selectedVideos.length === 0)}
          >
            Анализ выбранных
          </button>

          <button
              className="btn btn-secondary"
              type="button"
              onClick={() => void analyzeVisibleVideos()}
              disabled={busy || videos.length === 0}
          >
            Анализ всей ленты
          </button>
        </div>

        {aiStatus && (
            <div className="ai-status">
              {aiStatus}
            </div>
        )}
      </div>

      <div className="content-hint">
        Если выбрано несколько видео во вкладке «Редактор», AI обработает их. Если ничего не выбрано, кнопка «Анализ выбранных» обработает текущее открытое видео.
      </div>
    </div>
  )
}
