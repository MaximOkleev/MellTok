import { clip, mediaUrl } from '../site/video'
import { type TopVideoStat } from './types'
import { formatStatDuration, formatAverage, topVideoMeta } from './format'
import { type StudioModel } from './useStudio'

type TopVideosProps = {
  title: string
  videos?: TopVideoStat[] | null
  mode: Parameters<typeof topVideoMeta>[1]
  open: (id: number) => void
}

function TopVideos({ title, videos, mode, open }: TopVideosProps) {
  return (
    <div className="top-video-box">
      <strong>{title}</strong>
      {videos?.map(video => (
        <button key={video.id} type="button" className="top-video-row" onClick={() => open(video.id)}>
          {video.previewUrl
            ? <img src={mediaUrl(video.previewUrl)} alt="" />
            : <div className="top-video-empty">—</div>}
          <div>
            <span>{clip(video.caption || 'Видео #'+video.id, 48)}</span>
            <small>{topVideoMeta(video, mode)}</small>
          </div>
        </button>
      ))}
      {!videos?.length && <p>{mode === 'reports' ? 'Пока нет жалоб.' : 'Пока нет данных.'}</p>}
    </div>
  )
}

export function StatisticsTab({
  auth, videos, busy, stats, selectedVideos, openReportedVideo, loadStats, loadCatalogFilter,
  navigate
}: StudioModel['stats']) {
  return (
    <div className="content-tab-panel">
      <div className="content-section-title">
        <strong>Статистика проекта</strong>
        <span>Обновляется из backend</span>
      </div>

      <div className="content-stats-grid stats-grid-main">
        <div>
          <span>Всего видео</span>
          <strong>{stats?.videos ?? '—'}</strong>
        </div>

        <div>
          <span>Пользователи</span>
          <strong>{stats?.users ?? '—'}</strong>
        </div>

        <div>
          <span>Просмотры</span>
          <strong>{stats?.views ?? '—'}</strong>
        </div>

        <div>
          <span>Лайки</span>
          <strong>{stats?.likes ?? '—'}</strong>
        </div>

        <div>
          <span>Избранное</span>
          <strong>{stats?.favorites ?? '—'}</strong>
        </div>

        <button
            className="content-stat-button"
            type="button"
            onClick={() => navigate('/admin/reports')}
            disabled={busy}
        >
          <span>Жалобы</span>
          <strong>{stats?.reports ?? '—'}</strong>
        </button>
      </div>

      <div className="content-stats-grid stats-grid-extra">
        <div>
          <span>Видео в ленте</span>
          <strong>{videos.length}</strong>
        </div>

        <div>
          <span>Выбрано</span>
          <strong>{selectedVideos.length}</strong>
        </div>

        <div>
          <span>Новых сегодня</span>
          <strong>{stats?.newVideosToday ?? '—'}</strong>
        </div>

        <div>
          <span>Новых за неделю</span>
          <strong>{stats?.newVideosWeek ?? '—'}</strong>
        </div>

        <div>
          <span>Средняя длительность</span>
          <strong>{formatStatDuration(stats?.avgDurationSec)}</strong>
        </div>

        <div>
          <span>Лайков на видео</span>
          <strong>{formatAverage(stats?.avgLikesPerVideo)}</strong>
        </div>
      </div>

      <div className="content-stats-grid stats-grid-extra">
        <div><span>Средний прогресс</span><strong>{formatAverage(stats?.retention?.averageProgressPercent)}%</strong></div>
        <div><span>Досмотры</span><strong>{formatAverage(stats?.retention?.completionRatePercent)}%</strong></div>
        <div><span>Быстрые выходы</span><strong>{formatAverage(stats?.retention?.quickExitRatePercent)}%</strong></div>
        <div><span>Ошибки импорта</span><strong>{stats?.importStats?.errors ?? '—'}</strong></div>
        <div><span>Без превью</span><strong>{stats?.problems?.withoutPreview ?? '—'}</strong></div>
        <div><span>В карантине</span><strong>{stats?.problems?.quarantined ?? '—'}</strong></div>
      </div>

      <div className="content-section-title">
        <strong>Продуктовые метрики</strong>
        <span>За последние 30 дней, где применимо</span>
      </div>

      <div className="content-stats-grid stats-grid-extra">
        <div><span>DAU</span><strong>{stats?.activity?.dau ?? '—'}</strong></div>
        <div><span>WAU</span><strong>{stats?.activity?.wau ?? '—'}</strong></div>
        <div><span>MAU</span><strong>{stats?.activity?.mau ?? '—'}</strong></div>
        <div><span>Средняя сессия</span><strong>{formatStatDuration(stats?.sessions?.averageDurationSec)}</strong></div>
        <div><span>Видео / сессия</span><strong>{formatAverage(stats?.sessions?.videosPerSession)}</strong></div>
        <div><span>Сессии</span><strong>{stats?.sessions?.sessions ?? '—'}</strong></div>
      </div>

      <div className="content-stats-grid stats-grid-extra">
        <div><span>Retention D1</span><strong>{formatAverage(stats?.retention?.d1Percent)}%</strong></div>
        <div><span>Retention D7</span><strong>{formatAverage(stats?.retention?.d7Percent)}%</strong></div>
        <div><span>Retention D30</span><strong>{formatAverage(stats?.retention?.d30Percent)}%</strong></div>
        <div><span>Первый лайк</span><strong>{formatAverage(stats?.conversions?.firstLikeUserPercent)}%</strong></div>
        <div><span>Открыли избранное</span><strong>{formatAverage(stats?.conversions?.openedFavoritesUserPercent)}%</strong></div>
        <div><span>Показ → просмотр</span><strong>{formatAverage(stats?.conversions?.impressionToViewPercent)}%</strong></div>
      </div>

      <div className="content-stats-grid stats-grid-extra">
        <div><span>Просмотр → лайк</span><strong>{formatAverage(stats?.conversions?.viewToLikePercent)}%</strong></div>
        <div><span>Пропуск ≤1с</span><strong>{stats?.skips?.first1Sec ?? '—'}</strong></div>
        <div><span>Пропуск ≤3с</span><strong>{stats?.skips?.first3Sec ?? '—'}</strong></div>
        <div><span>Пропуск ≤5с</span><strong>{stats?.skips?.first5Sec ?? '—'}</strong></div>
        <div><span>Пустые поиски</span><strong>{formatAverage(stats?.searchAnalytics?.emptySearchPercent)}%</strong></div>
        <div><span>Новые: просмотр → лайк</span><strong>{formatAverage(stats?.recommendationQuality?.newUserViewToLikePercent)}%</strong></div>
      </div>

      <div className="top-stats-grid">
        <div className="top-stat-box">
          <strong>Воронка видео</strong>
          {[
            ['Показано', stats?.funnel?.shown],
            ['Старт воспроизведения', stats?.funnel?.playbackStarted],
            ['Просмотрено 25%', stats?.funnel?.watched25],
            ['Просмотрено 50%', stats?.funnel?.watched50],
            ['Просмотрено 90%', stats?.funnel?.watched90],
            ['Лайк', stats?.funnel?.liked],
            ['Избранное', stats?.funnel?.favorited]
          ].map(([name, total]) => (
              <div key={name} className="analytics-row">
                <span>{name}</span>
                <b>{total ?? '—'}</b>
              </div>
          ))}
        </div>

        <div className="top-stat-box">
          <strong>Поиск без результатов</strong>
          {(stats?.searchAnalytics?.topZeroResultQueries ?? []).map((item) => (
              <div key={item.name} className="analytics-row">
                <span>{item.name || 'Пустой запрос'}</span>
                <b>{item.total}</b>
              </div>
          ))}
          {(stats?.searchAnalytics?.topZeroResultQueries ?? []).length === 0 && <p>Пока нет данных.</p>}
        </div>
      </div>

      <div className="top-stats-grid">
        <div className="top-stat-box">
          <strong>Watch time по категориям</strong>
          {(stats?.categoryWatchTime ?? []).map((item) => (
              <div key={item.name} className="analytics-row">
                <span>{item.name}</span>
                <b>{formatStatDuration(item.averageWatchTimeSec)}</b>
              </div>
          ))}
          {(stats?.categoryWatchTime ?? []).length === 0 && <p>Пока нет данных.</p>}
        </div>

        <div className="top-stat-box">
          <strong>Качество рекомендаций</strong>
          <div className="analytics-row"><span>Новые: досмотры 90%</span><b>{formatAverage(stats?.recommendationQuality?.newUserCompletionPercent)}%</b></div>
          <div className="analytics-row"><span>Старые: просмотр → лайк</span><b>{formatAverage(stats?.recommendationQuality?.returningUserViewToLikePercent)}%</b></div>
          <div className="analytics-row"><span>Старые: досмотры 90%</span><b>{formatAverage(stats?.recommendationQuality?.returningUserCompletionPercent)}%</b></div>
        </div>
      </div>

      <div className="top-stats-grid">
        <div className="top-stat-box">
          <strong>Топ категорий</strong>

          {(stats?.topCategories ?? []).map((item) => (
              <button
                  key={item.name}
                  type="button"
                  className="top-stat-row"
                  onClick={() => void loadCatalogFilter('category',item.name)}
              >
                <span>{item.name}</span>
                <b>{item.total}</b>
              </button>
          ))}

          {(stats?.topCategories ?? []).length === 0 && (
              <p>Пока нет данных.</p>
          )}
        </div>

        <div className="top-stat-box">
          <strong>Топ тегов</strong>

          {(stats?.topTags ?? []).map((item) => (
              <button
                  key={item.name}
                  type="button"
                  className="top-stat-row"
                  onClick={() => void loadCatalogFilter('tag',item.name)}
              >
                <span>{item.name}</span>
                <b>{item.total}</b>
              </button>
          ))}

          {(stats?.topTags ?? []).length === 0 && (
              <p>Пока нет данных.</p>
          )}
        </div>
      </div>
      <div className="top-videos-grid">
        <TopVideos title="Топ видео по просмотрам" videos={stats?.topByViews} mode="views" open={openReportedVideo}/>
        <TopVideos title="Топ видео по лайкам" videos={stats?.topByLikes} mode="likes" open={openReportedVideo}/>
      </div>

      <div className="top-videos-grid top-videos-grid-wide">
        <TopVideos title="Топ видео по рейтингу" videos={stats?.topByRating} mode="rating" open={openReportedVideo}/>
        <TopVideos title="Топ по избранному" videos={stats?.topByFavorites} mode="favorites" open={openReportedVideo}/>
      </div>

      <div className="top-videos-grid top-videos-grid-wide">
        <TopVideos title="Топ по качеству" videos={stats?.topByQuality} mode="quality" open={openReportedVideo}/>
        <TopVideos title="Спорные видео" videos={stats?.controversialVideos} mode="reports" open={openReportedVideo}/>
        <div className="rating-info-box">
          <strong>Как считается рейтинг</strong>
          <span>Просмотр: +1</span>
          <span>Лайк: +3</span>
          <span>Избранное: +5</span>
          <span>Жалоба: -10</span>
        </div>
      </div>
      <button className="btn btn-secondary" type="button" onClick={()=>auth?.sessionKey && void loadStats(auth.sessionKey)}
          disabled={busy}
      >
        Обновить статистику
      </button>
    </div>
  )
}
