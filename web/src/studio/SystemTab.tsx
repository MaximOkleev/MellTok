import { formatStatDuration, formatBytes } from './format'
import { type StudioModel } from './useStudio'
import { StorageStatus } from './StorageStatus'

export function SystemTab({ busy, systemDiagnostics, loadSystemDiagnostics }: StudioModel['system']) {
  return (
    <div className="content-tab-panel">
      <div className="content-section-title">
        <strong>Состояние системы</strong>
        <button className="btn btn-secondary" type="button" onClick={() => void loadSystemDiagnostics()} disabled={busy}>Обновить</button>
      </div>
      <div className="system-health-grid">
        {(['backup', 'integrity'] as const).map(name => {
          const check = systemDiagnostics?.[name]
          const status = check?.status ?? 'UNKNOWN'
          const labels: Record<string,string> = { UP:'В порядке', DOWN:'Ошибка', STALE:'Данные устарели', UNKNOWN:'Нет данных' }
          return <div key={name} className={`system-health-card status-${status === 'UP' ? 'up' : 'down'}`}>
            <span>{name === 'backup' ? 'Резервная копия' : 'Сверка каталога'}</span>
            <strong role={status === 'DOWN' || status === 'STALE' ? 'alert' : undefined}>{labels[status]}</strong>
            <small>{check?.message?.replace(/\d{4}-\d\d-\d\dT[\d:]+Z/g, time => new Date(time).toLocaleString('ru-RU'))}</small>
          </div>
        })}
        {(['backend', 'database', 'importer', 'ollama'] as const).map((name) => (
            <div key={name} className={`system-health-card status-${systemDiagnostics?.[name].status?.toLowerCase() ?? 'unknown'}`}>
              <span>{name}</span>
              <strong>{systemDiagnostics?.[name].status ?? '—'}</strong>
              <small>{systemDiagnostics?.[name].message || 'Без ошибок'}</small>
            </div>
        ))}
      </div>
      <div className="content-section-title"><strong>Хранилище</strong></div>
      <StorageStatus state={systemDiagnostics?.storage} busy={busy}/>
      <div className="content-stats-grid stats-grid-extra">
        <div><span>Свободно на диске</span><strong>{formatBytes(systemDiagnostics?.storage.usableBytes)}</strong></div>
        <div><span>Объём диска</span><strong>{formatBytes(systemDiagnostics?.storage.totalBytes)}</strong></div>
        <div><span>Лимит библиотеки</span><strong>{systemDiagnostics?.storage.configuredMaxBytes === 0 ? 'Без лимита' : formatBytes(systemDiagnostics?.storage.configuredMaxBytes)}</strong></div>
        <div><span>Файлов</span><strong>{systemDiagnostics?.storage.fileCount ?? '—'}</strong></div>
        <div><span>Видео в БД</span><strong>{systemDiagnostics?.storage.databaseVideoCount ?? '—'}</strong></div>
        <div><span>Файлы без БД</span><strong>{systemDiagnostics?.storage.orphanFiles ?? '—'}</strong></div>
        <div><span>Записи без файлов</span><strong>{systemDiagnostics?.storage.missingFiles ?? '—'}</strong></div>
      </div>
      <div className="content-hint">{systemDiagnostics?.storage.directory || 'Каталог хранилища ещё не проверен.'}</div>

      <div className="content-section-title">
        <strong>Наблюдаемость</strong>
        <span>Prometheus: /actuator/prometheus</span>
      </div>
      <div className="content-stats-grid stats-grid-extra">
        <div><span>Средний импорт</span><strong>{formatStatDuration(systemDiagnostics?.observability.avgImportSeconds)}</strong></div>
        <div><span>Средний FFmpeg</span><strong>{formatStatDuration(systemDiagnostics?.observability.avgFfmpegSeconds)}</strong></div>
        <div><span>Средний AI</span><strong>{formatStatDuration(systemDiagnostics?.observability.avgAiSeconds)}</strong></div>
        <div><span>Прирост диска / день</span><strong>{formatBytes(systemDiagnostics?.observability.diskFillBytesPerDay)}</strong></div>
        <div><span>Диск закончится</span><strong>{systemDiagnostics?.observability.storageExhaustionDate ?? 'Нет данных'}</strong></div>
        <div><span>HTTP ошибок</span><strong>{systemDiagnostics?.observability.frequentErrors.reduce((sum, item) => sum + item.total, 0) ?? '—'}</strong></div>
      </div>
      <div className="top-stat-box">
        <strong>Частые ошибки</strong>
        {(systemDiagnostics?.observability.frequentErrors ?? []).map((item) => (
            <div key={item.name} className="analytics-row">
              <span>{item.name}</span>
              <b>{item.total}</b>
            </div>
        ))}
        {(systemDiagnostics?.observability.frequentErrors ?? []).length === 0 && <p>Пока нет ошибок.</p>}
      </div>
    </div>
  )
}
