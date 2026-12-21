import { type VideoDto as Video } from '../api/video-api'
import { smartTitle } from '../site/video'
import { type VideoActions } from '../feed/useVideoActions'
import React from 'react'

const reportReasons = [
  'Спам',
  'Плохое качество',
  'Дубликат',
  'Не тот тег',
  'Не та категория',
  'Неподходящее видео',
  'Проблема со звуком'
]

type Props = {
  actions: VideoActions
  selectedVideo: Video | null
}

export function ReportDialog({ actions, selectedVideo }: Props) {
  const {
    reportCustomReason, setReportCustomReason, reportReason, setReportReason, reportSelected,
    setShowReportDialog
  } = actions
  if (!selectedVideo) return null

  return (
    <div className="modal-backdrop" onClick={() => setShowReportDialog(false)}>
      <div className="report-modal" onClick={(event) => event.stopPropagation()}>
        <div className="users-modal-head">
          <div>
            <h2>Пожаловаться</h2>
            <p>{smartTitle(selectedVideo)}</p>
          </div>

          <button className="btn btn-danger" type="button" onClick={() => setShowReportDialog(false)}>
            Закрыть
          </button>
        </div>

        <div className="report-reasons">
          {reportReasons.map((reason) => (
              <button
                  key={reason}
                  type="button"
                  className={reportReason === reason ? 'active' : ''}
                  aria-pressed={reportReason === reason}
                  onClick={() => setReportReason(reason)}
              >
                {reason}
              </button>
          ))}
        </div>

        <input
            value={reportCustomReason}
            onChange={(event: React.ChangeEvent<HTMLInputElement>) => {
              setReportCustomReason(event.target.value)
              setReportReason('Другое')
            }}
            placeholder="Другое: напишите причину"
        />

        <button
            className="btn btn-primary"
            type="button"
            onClick={() => void reportSelected(reportCustomReason.trim() || reportReason)}
        >
          Отправить жалобу
        </button>
      </div>
    </div>
  )
}
