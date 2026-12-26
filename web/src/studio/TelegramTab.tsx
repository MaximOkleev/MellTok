import { type StudioModel } from './useStudio'
import { StorageStatus } from './StorageStatus'

export function TelegramTab({
  busy, error, telegramStatus, telegramStatusText, checkTelegramImporter, importTelegram
}: StudioModel['telegram']) {
  return (
    <div className="content-tab-panel">
      <div className="telegram-center-card telegram-live-card">
        <div>
          <strong>Импорт из Telegram</strong>
          <span>Выберите, сколько новых видео загрузить, или запустите полную синхронизацию.</span>
        </div>

        <StorageStatus state={telegramStatus} busy={busy} resume={() => void importTelegram()}/>
        <div className="telegram-actions-grid">
          <button className="btn btn-secondary" type="button" onClick={() => void checkTelegramImporter()} disabled={busy}>
            Проверить
          </button>

          <button className="btn btn-secondary" type="button" onClick={() => void importTelegram(20, 'incremental')} disabled={busy}>
            Импорт 20
          </button>

          <button className="btn btn-secondary" type="button" onClick={() => void importTelegram(100, 'incremental')} disabled={busy}>
            Импорт 100
          </button>

          <button className="btn btn-primary" type="button" onClick={() => void importTelegram(500, 'full')} disabled={busy}>
            Полная синхронизация
          </button>
        </div>

        {telegramStatusText && (
            <div className={`telegram-status ${error ? 'telegram-status-error' : ''}`}>
              {telegramStatusText}
            </div>
        )}

        {telegramStatus && telegramStatus.downloaded != null && (
            <div className="telegram-result-grid">
              <div><span>Скачано</span><strong>{telegramStatus.downloaded ?? '—'}</strong></div>
              <div><span>Добавлено</span><strong>{telegramStatus.registered ?? '—'}</strong></div>
              <div><span>Пропущено</span><strong>{telegramStatus.skipped ?? '—'}</strong></div>
              <div><span>Превью</span><strong>{telegramStatus.previewed ?? '—'}</strong></div>
              <div><span>Ошибки</span><strong>{telegramStatus.errors ?? 0}</strong></div>
            </div>
        )}

        {telegramStatus?.errorDetails && telegramStatus.errorDetails.length > 0 && (
            <div className="telegram-errors">
              {telegramStatus.errorDetails.slice(0, 5).map((item, index) => (
                  <p key={`${item}-${index}`}>{item}</p>
              ))}
            </div>
        )}
      </div>

      <div className="content-hint">
        При паузе проверьте свободное место в разделе «Система». Видео из библиотеки останутся доступны.
      </div>
    </div>
  )
}
