import { StudioCatalog } from './Catalog'
import { quickCategories, quickTags } from './categories'
import { type StudioModel } from './useStudio'
import React from 'react'

export function FiltersTab({
  videos, setSelectedId, busy, setDialog, catalog, adminIssue, setAdminIssue, bulkFilterCategory,
  setBulkFilterCategory, bulkFilterTag, setBulkFilterTag, openReportedVideo, loadAdminVideos,
  loadCatalogFilter
}: StudioModel['filters']) {
  return (
    <div className="content-tab-panel">
      <div className="content-section-title">
        <strong>Фильтры каталога</strong>
        <span>В подборке · {videos.length}</span>
      </div>

      <div className="content-block">
        <div className="content-block-head">
          <strong>Категории</strong>
          <span>Крупные группы видео</span>
        </div>

        <div className="quick-categories">
          {quickCategories.map((category) => (
              <button
                  key={category}
                  type="button"
                  className={bulkFilterCategory === category ? 'active' : ''}
                  onClick={() => void loadCatalogFilter('category',category)}
                  disabled={busy}
              >
                {category}
              </button>
          ))}
        </div>
      </div>

      <div className="content-block">
        <div className="content-block-head">
          <strong>Быстрые теги</strong>
          <span>Твои основные метки</span>
        </div>

        <div className="quick-tags">
          {quickTags.map((tag) => (
              <button
                  key={tag}
                  type="button"
                  className={bulkFilterTag === tag ? 'active' : ''}
                  onClick={() => void loadCatalogFilter('tag',tag)}
                  disabled={busy}
              >
                {tag}
              </button>
          ))}
        </div>
      </div>

      <div className="bulk-filter-grid">
        <input
            value={bulkFilterCategory}
            onChange={(event: React.ChangeEvent<HTMLInputElement>) => setBulkFilterCategory(event.target.value)}
            placeholder="Найти по категории"
        />

        <button className="btn btn-secondary" type="button" onClick={() => void loadCatalogFilter('category',bulkFilterCategory)} disabled={busy}>
          Категория
        </button>

        <input
            value={bulkFilterTag}
            onChange={(event: React.ChangeEvent<HTMLInputElement>) => setBulkFilterTag(event.target.value)}
            placeholder="Найти по тегу"
        />

        <button className="btn btn-secondary" type="button" onClick={() => void loadCatalogFilter('tag',bulkFilterTag)} disabled={busy}>
          Тег
        </button>

        <select aria-label="Фильтр видео" value={adminIssue} onChange={(event) => setAdminIssue(event.target.value)}>
          <option value="">Все административные видео</option>
          <option value="no_preview">Без превью</option>
          <option value="no_duration">Без длительности</option>
          <option value="no_category">Без категории</option>
          <option value="no_tags">Без тегов</option>
          <option value="ai_review">AI не уверен</option>
          <option value="failed">Ошибка обработки</option>
          <option value="quarantined">Карантин</option>
        </select>

        <button className="btn btn-secondary" type="button" onClick={() => void loadAdminVideos()} disabled={busy}>
          Применить
        </button>
      </div>

      <div className="content-actions-row">
        <button
            className="btn btn-secondary"
            type="button"
            onClick={() => {setAdminIssue('');void loadAdminVideos('')}}
            disabled={busy}
        >
          Последние 50 видео
        </button>

        <button
            className="btn btn-ghost"
            type="button"
            onClick={() => {
              setBulkFilterCategory('')
              setBulkFilterTag('')
              setAdminIssue('')
              void loadAdminVideos('')
            }}
            disabled={busy}
        >
          Сбросить фильтры
        </button>
      </div>
      <StudioCatalog videos={videos} page={catalog} busy={busy} preview={id=>void openReportedVideo(id)}
        switchPage={page=>void loadAdminVideos(catalog?.issue,catalog?.status,page)}
        edit={id=>{setSelectedId(id);setDialog('edit')}}/>
    </div>
  )
}
