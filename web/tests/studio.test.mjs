import test from 'node:test'
import assert from 'node:assert/strict'
import { loadSource, moduleUrl } from './load-source.mjs'

const { formatBytes, formatStatDuration, formatAverage, topVideoMeta, videoAnalysisLabel, unknownShare,
  storageMessage, canResumeImport } = await loadSource('studio/format.ts')
const { ApiError, userMessageForApiError } = await loadSource('api/errors.ts')

test('non-finite statistics use the missing-data placeholder', () => {
  for (const value of [Infinity, -Infinity, NaN]) {
    assert.equal(formatStatDuration(value), '—')
    assert.equal(formatAverage(value), '—')
  }
})

test('disk reserve and quota pauses are separate from an import failure', () => {
  assert.match(storageMessage({ pauseReason: 'quota' }), /лимит/)
  assert.match(storageMessage({ pauseReason: 'disk_reserve' }), /резерв/)
  assert.equal(storageMessage({ pauseReason: null }), '')
  assert.equal(canResumeImport({ status: 'paused' }), true)
  assert.equal(canResumeImport({ status: 'ok', pausedJobs: 1, pauseReason: null }), true)
  assert.equal(canResumeImport({ pausedJobs: 0 }), false)
  assert.equal(canResumeImport(null), false)
  assert.match(videoAnalysisLabel({ aiStatus: 'FAILED', aiError: 'STORAGE_QUOTA' }), /превью.*места/)
})

test('manual upload capacity errors include a way to retry', () => {
  assert.match(userMessageForApiError(new ApiError(413, 'PAYLOAD_TOO_LARGE', 'nginx')), /лимит загрузки/)
  const status = code => userMessageForApiError(new ApiError(507, code, 'technical reason'))
  assert.match(status('STORAGE_QUOTA'), /лимит.*повторите/)
  assert.match(status('STORAGE_DISK_RESERVE'), /резерв.*повторите/)
  assert.match(status('unknown'), /Система/)
})
const { interestTopics, quickCategories, normalizeInterests } = await loadSource('studio/categories.ts')
const formatUrl = await moduleUrl('studio/format.ts')
const { queueTitle, requiresConfirmation, waitForAiJob, analysisResult, combineAnalysisJobs, aiJobProgress, isTerminalAiJob } = await loadSource('studio/jobs.ts', source => source
  .replace("'./format'", JSON.stringify(formatUrl))
  .replace("import { getVideoAiJob } from '../api/admin-api'", "const getVideoAiJob = () => { throw Error('unexpected poll') }"))

test('queue distinguishes waiting, pause, running and completion without counting only READY', () => {
  const saved = { waiting: 105, running: 0, batchTotal: 105, paused: false }
  assert.equal(queueTitle(saved), 'Ожидает исполнителя')
  assert.equal(queueTitle({ ...saved, paused: true }), 'Очередь на паузе')
  assert.equal(queueTitle({ ...saved, running: 1 }), 'Идёт анализ')
  assert.match(queueTitle({ ...saved, running: 1, paused: true }), /после/)
  assert.equal(queueTitle({ ...saved, waiting: 0 }), 'Обработка завершена')
  assert.equal(requiresConfirmation(1), false)
  assert.equal(requiresConfirmation(19), false)
  assert.equal(requiresConfirmation(20), true)
})

test('a queued job stays pending without becoming an error on the client', async () => {
  const job = {id: '12345678-abcdef', status: 'QUEUED', updated: 1, videos: []}
  const notices = []
  const result = await waitForAiJob('session', job, () => true, value => notices.push(aiJobProgress(value)), 0)
  assert.equal(result, job)
  assert.equal(isTerminalAiJob(result), false)
  assert.match(notices[0], /Ожидает исполнителя.*тем определено: 1/)
  assert.match(aiJobProgress({...job, status: 'PROCESSING'}), /Обработка в процессе/)
})

test('catalog retry combines outcomes even when a later job fails', () => {
  const combined = combineAnalysisJobs([
    { status: 'READY', updated: 100, videos: [{id: 1, aiStatus: 'READY'}] },
    { status: 'FAILED', updated: 3, videos: [{id: 104, aiStatus: 'FAILED', aiError: 'MODEL_ERROR'}] }
  ])
  assert.equal(combined.updated, 103)
  assert.equal(combined.status, 'FAILED')
  assert.deepEqual(combined.videos.map(v => v.id), [1,104])
  assert.equal(analysisResult(combined).hasErrors, true)
})

test('a failed AI batch still updates successful, unknown and failed cards', async () => {
  const job = { status: 'FAILED', updated: 1, videos: [
    { id: 2, aiStatus: 'READY', category: 'Игры' },
    { id: 3, aiStatus: 'UNKNOWN' },
    { id: 4, aiStatus: 'FAILED', aiError: 'model_missing', previewUrl: '/new' }
  ] }
  const result = await waitForAiJob('session', job, () => true)
  const { merge, hasErrors, summary } = analysisResult(result)
  const other = { id: 1 }
  const videos = merge([other, { id: 2 }, { id: 3, category: 'Спорт' }, { id: 4, processingStatus: 'READY' }])
  assert.equal(videos[0], other)
  assert.equal(videos[1].category, 'Игры')
  assert.equal(videos[2].category, 'Спорт')
  assert.equal(videos[3].previewUrl, '/new')
  assert.equal(videos[3].processingStatus, 'READY')
  assert.equal(hasErrors, true)
  assert.match(summary, /Без точной темы — 1.*Ошибок — 1.*Модель не установлена/)
  assert.equal(await waitForAiJob('session', job, () => false), undefined)
})

test('unknown analysis is separate from failure without returned rows', () => {
  const unknown = analysisResult({ status: 'READY', updated: 0, videos: [{ id: 1, aiStatus: 'UNKNOWN' }] })
  assert.equal(unknown.hasErrors, false)
  assert.match(unknown.summary, /Предыдущие метки сохранены/)
  const failed = analysisResult({ status: 'FAILED', updated: 0, error: 'raw backend stack trace' })
  assert.equal(failed.hasErrors, true)
  assert.match(failed.summary, /Ошибка анализа/)
  assert.doesNotMatch(failed.summary, /stack trace/)
})

test('model failures do not look like unknown topics and do not expose raw errors', () => {
  assert.equal(videoAnalysisLabel({ aiStatus: 'UNKNOWN' }), 'ИИ не определил тему')
  assert.equal(videoAnalysisLabel({ aiStatus: 'FAILED', aiError: 'MODEL_MISSING' }), 'Модель не установлена')
  assert.equal(videoAnalysisLabel({ aiStatus: 'FAILED', aiError: 'traceback' }), 'Ошибка анализа')
  assert.equal(unknownShare(0, 0), '—')
  assert.equal(unknownShare(1, 4).replace(/\s/g, ''), '25%')
})

test('interests share catalog topics and merge legacy aliases without selecting placeholders', () => {
  assert.deepEqual(quickCategories, [...interestTopics, 'Другое'])
  assert.equal(interestTopics.length, 10)
  assert.deepEqual(normalizeInterests(['Другое', 'Путешествия', 'места', 'ИГРЫ']), ['игры', 'места'])
  assert.deepEqual(normalizeInterests(['Путешествия']), ['места'])
})

test('statistics distinguish missing data from zero', () => {
  assert.equal(formatBytes(undefined), '—')
  assert.equal(formatBytes(0), '0 Б')
  assert.equal(formatBytes(1536), '1.5 КБ')
  assert.equal(formatStatDuration(null), '—')
  assert.equal(formatStatDuration(0), '0:00')
  assert.equal(formatStatDuration(59.9), '1:00')
})

test('ranking rows show the metric for the selected list first', () => {
  const video = { views: 15, likes: 8, reports: 5, qualityScore: 4.25, rating: 7 }
  assert.equal(topVideoMeta(video, 'views'), '15 просмотров · 8 лайков')
  assert.equal(topVideoMeta(video, 'likes'), '8 лайков · 15 просмотров')
  assert.equal(topVideoMeta(video, 'favorites'), '0 в избранном · рейтинг 7')
  assert.equal(topVideoMeta(video, 'reports'), '5 жалоб · рейтинг 7')
  assert.equal(topVideoMeta(video, 'rating'), 'рейтинг 7 · качество 4.3')
  assert.equal(topVideoMeta(video, 'quality'), 'качество 4.3 · 15 просмотров')
})
