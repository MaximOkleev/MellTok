import { smartTitle, mediaUrl } from '../site/video'
import { type StudioModel } from './useStudio'
import React from 'react'
import { quickCategories } from './categories'
import { videoAnalysisLabel } from './format'

export function EditorTab({
  videos, busy, selectedVideos, bulkCategory, setBulkCategory, bulkTag, setBulkTag, bulkTagRemove,
  setBulkTagRemove, bulkStatus, setBulkStatus, uploadFile, setUploadFile, uploadCaption,
  setUploadCaption, uploadPause, selectedVideo, uploadVideo, reprocessSelected, toggleVideoSelection,
  clearSelectedVideos, selectVisibleVideos, selectCurrentVideo, bulkDeleteVideos,
  bulkUpdateVideos, reviewMedia, setReviewMedia, openUploadReview, approveUploadReview
}: StudioModel['editor']) {
  return (
    <div className="content-tab-panel">
      <div className="upload-panel">
        <div className="upload-panel-head">
          <div>
            <strong>Ручная загрузка</strong>
            <span>Добавьте видео с компьютера</span>
          </div>

          <small>MP4, MOV, WEBM</small>
        </div>

        <div className="upload-panel-body">
          <label className={`upload-picker ${uploadFile ? 'has-file' : ''}`}>
            <input
                className="upload-native-input"
                type="file"
                accept=".mp4,.mov,.webm,.mkv,.avi,.m4v"
                onChange={(event) => setUploadFile(event.target.files?.[0] ?? null)}
            />

            <span className="upload-picker-icon" aria-hidden="true">+</span>

            <span className="upload-picker-copy">
        <strong>{uploadFile ? uploadFile.name : 'Выберите видео'}</strong>
        <small>
          {uploadFile
              ? `${(uploadFile.size / 1024 / 1024).toFixed(1)} МБ`
              : 'MP4, MOV, WebM, MKV, AVI или M4V'}
        </small>
      </span>

            <span className="upload-picker-button">
        {uploadFile ? 'Заменить' : 'Выбрать'}
      </span>
          </label>

          <input
              className="upload-caption-input"
              value={uploadCaption}
              onChange={(event) => setUploadCaption(event.target.value)}
              placeholder="Название или описание видео"
          />

          <button
              className="btn btn-primary upload-submit"
              type="button"
              onClick={() => void uploadVideo()}
              disabled={busy || !uploadFile}
          >
            {busy ? 'Загрузка…' : uploadPause ? 'Повторить загрузку' : 'Загрузить'}
          </button>
        </div>
        {uploadPause && <p className="storage-pause" role="alert">{uploadPause}</p>}
      </div>
      {reviewMedia && (
        <section className="upload-panel">
          <h3>Ручная проверка видео #{reviewMedia.id}</h3>
          <video key={reviewMedia.url} src={mediaUrl(reviewMedia.url)} controls preload="metadata" style={{ maxWidth: '100%', maxHeight: 420 }} />
          <p>Проверка ИИ: {({
            PENDING: 'ожидает локального обработчика', CLEAR: 'на выборочных кадрах явных признаков не найдено',
            SENSITIVE: 'возможен чувствительный контент', VIOLENCE: 'возможное насилие', UNCERTAIN: 'неопределённый результат'
          })[reviewMedia.uploadReview || 'UNCERTAIN']}. ИИ не заменяет просмотр.</p>
          {reviewMedia.publicationRights === 'UNKNOWN' && <p>Перед публикацией нужно подтвердить право на распространение. Автор: {reviewMedia.sourceAuthor || 'не указан'}.</p>}
          {reviewMedia.sourceMessageUrl && <p>Источник: <a href={reviewMedia.sourceMessageUrl.startsWith('https://t.me/') ? reviewMedia.sourceMessageUrl : undefined} target="_blank" rel="noreferrer">Telegram</a></p>}
          {reviewMedia.similarVideoId != null && <p>Возможный визуальный дубль видео #{reviewMedia.similarVideoId}.</p>}
          <button type="button" className="btn btn-primary" disabled={busy} onClick={() => void approveUploadReview()}>Просмотрено: одобрить публикацию</button>
          <button type="button" className="btn btn-secondary" onClick={() => setReviewMedia(null)}>Закрыть</button>
        </section>
      )}
      <div className="bulk-panel bulk-modal-panel">
        <div className="bulk-head">
          <div>
            <strong>Выбор видео</strong>
            <span>Выбрано: {selectedVideos.length}</span>
          </div>

          <div className="bulk-mini-actions">
            <button className="bulk-link" type="button" onClick={selectCurrentVideo} disabled={!selectedVideo}>
              Текущее
            </button>

            <button className="bulk-link" type="button" onClick={selectVisibleVideos} disabled={videos.length === 0}>
              Все в ленте
            </button>

            <button className="bulk-link" type="button" onClick={clearSelectedVideos} disabled={selectedVideos.length === 0}>
              Сброс
            </button>
          </div>
        </div>

        <div className="bulk-fields">
          <select aria-label="Категория выбранных видео" value={bulkCategory} onChange={event => setBulkCategory(event.target.value)}>
            <option value="">Не менять категорию</option>
            {quickCategories.map(category => <option key={category}>{category}</option>)}
          </select>

          <input
              value={bulkTag}
              onChange={(event: React.ChangeEvent<HTMLInputElement>) => setBulkTag(event.target.value)}
              placeholder="Добавить тег"
          />

          <input
              value={bulkTagRemove}
              onChange={(event) => setBulkTagRemove(event.target.value)}
              placeholder="Удалить тег"
          />

          <select aria-label="Статус выбранных видео" value={bulkStatus} onChange={(event) => setBulkStatus(event.target.value)}>
            <option value="">Не менять статус</option>
            <option value="ACTIVE">Показывать</option>
            <option value="HIDDEN">Скрыть</option>
            <option value="QUARANTINED">Карантин</option>
          </select>
        </div>

        <div className="bulk-actions">
          <button
              className="btn btn-secondary"
              type="button"
              onClick={() => void bulkUpdateVideos()}
              disabled={busy || selectedVideos.length === 0 || (!bulkCategory.trim() && !bulkTag.trim() && !bulkTagRemove.trim() && !bulkStatus)}
          >
            Применить
          </button>

          <button
              className="btn btn-danger"
              type="button"
              onClick={() => void bulkDeleteVideos()}
              disabled={busy || selectedVideos.length === 0}
          >
            Удалить выбранные
          </button>
        </div>

        <button className="btn btn-secondary" type="button" onClick={() => void reprocessSelected()} disabled={busy || !selectedVideo}>
          Повторно обработать текущее
        </button>
      </div>

      <div className="bulk-video-list">
        {videos.map((video) => (
          <React.Fragment key={video.id}>
            <label className={`bulk-video-row ${selectedVideos.includes(video.id) ? 'selected' : ''}`} key={video.id}>
              <input
                  type="checkbox"
                  checked={selectedVideos.includes(video.id)}
                  onChange={() => toggleVideoSelection(video.id)}
              />

              {video.previewUrl && (
                  <img src={mediaUrl(video.previewUrl)} alt="" />
              )}

              <div>
                <strong>{smartTitle(video)}</strong>
                <span>
                  {video.category || 'Без категории'} · {video.tags || 'без тегов'}
                </span>
                {video.aiStatus && <span>{videoAnalysisLabel(video)}</span>}
              </div>
            </label>
            {video.uploadReview && !video.uploadApprovedAt && <button type="button" className="btn btn-secondary" disabled={busy} onClick={() => void openUploadReview(video.id)}>Проверить загрузку #{video.id}</button>}
          </React.Fragment>
        ))}

        {videos.length === 0 && (
            <div className="users-empty">
              В ленте нет видео.
            </div>
        )}
      </div>
    </div>
  )
}
