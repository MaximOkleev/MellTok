import { canResumeImport, formatBytes, storageMessage } from './format'
import type { TelegramImportResult } from './types'

export function StorageStatus({ state, resume, busy }: {
  state?: TelegramImportResult | null
  resume?: () => void
  busy: boolean
}) {
  if (!state) return null
  const reason = storageMessage(state)
  const pending = canResumeImport(state)
  return <>
    {(reason || pending) && <div className="storage-pause" role="status">
      <div>
        <b>{reason ? 'Недостаточно места' : 'Можно продолжить импорт'}</b>
        {reason && <p>{reason}</p>}
        {!!state.pausedJobs && <p>В очереди — {state.pausedJobs}</p>}
        {!!state.requiredBytes && <p>Для загрузки нужно {formatBytes(state.requiredBytes)}.</p>}
        {pending && <p>Сначала загрузятся отложенные видео.</p>}
      </div>
      {pending && resume && <button className="btn btn-primary" type="button" disabled={busy}
        onClick={resume}>Продолжить импорт</button>}
    </div>}
    {state.availableBytes != null && <div className="storage-metrics">
      <div><span>Доступно для загрузки</span><strong>{formatBytes(state.availableBytes)}</strong></div>
      <div><span>Занято файлами</span><strong>{formatBytes(state.usedBytes)}</strong></div>
      <div><span>Резерв загрузок</span><strong>{formatBytes(state.reservedBytes)}</strong></div>
      <div><span>Резерв диска</span><strong>{formatBytes(state.minFreeBytes)}</strong></div>
    </div>}
  </>
}
