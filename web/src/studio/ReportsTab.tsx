import { mediaUrl } from '../site/video'
import { type StudioModel } from './useStudio'

export function ReportsTab({
  adminReports, closeReport, openReportedVideo, restoreReportedVideo, deleteReportedVideo
}: StudioModel['reports']) {
  return (
    <div className="content-tab-panel">
      <h2>Жалобы</h2>
      <div className="reports-list">
        {adminReports.map((report) => (
            <div className="report-card" key={report.id}>
              <button
                  className="report-preview"
                  type="button"
                  onClick={() => void openReportedVideo(report.videoId)}
              >
                {report.videoPreviewUrl ? (
                    <img src={mediaUrl(report.videoPreviewUrl)} alt="" />
                ) : (
                    <div className="report-preview-empty">Нет превью</div>
                )}
              </button>

              <div className="report-body">
                <div className="report-title-row">
                  <div>
                    <strong>{report.videoCaption || `Видео #${report.videoId}`}</strong>
                    <span>
                Видео #{report.videoId} · Пользователь #{report.userId}
              </span>
                  </div>

                  <small>{report.status}</small>
                </div>

                <div className="report-reason-box">
                  <span>Причина жалобы</span>
                  <p>{report.reason}</p>
                </div>

                <div className="report-meta-line">
                  <span>Категория: {report.videoCategory || '—'}</span>
                  <span>Теги: {report.videoTags || '—'}</span>
                </div>

                <div className="report-date">
                  {report.createdAt}
                </div>
              </div>

              <div className="report-actions">
                <button className="btn btn-secondary" type="button" onClick={() => void openReportedVideo(report.videoId)}>
                  Открыть
                </button>

                <button className="btn btn-secondary" type="button" onClick={() => void closeReport(report.id)}>
                  Закрыть
                </button>

                {report.videoStatus === 'QUARANTINED' && (
                    <button className="btn btn-primary" type="button" onClick={() => void restoreReportedVideo(report)}>
                      Вернуть в ленту
                    </button>
                )}

                <button className="btn btn-danger" type="button" onClick={() => void deleteReportedVideo(report)}>
                  Удалить видео
                </button>
              </div>
            </div>
        ))}

        {adminReports.length === 0 && (
            <div className="users-empty">
              Открытых жалоб нет.
            </div>
        )}
      </div>
    </div>
  )
}
