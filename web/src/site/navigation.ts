import type { VideoDto } from '../api/video-api'

export type FeedMode = 'feed' | 'recommended' | 'popular' | 'latest' | 'favorites' | 'history' | 'continue' | 'search' | 'collection'
export type Filters = { q: string; tag: string; category: string; sort: string; strict?: boolean }
export const emptyFilters: Filters = { q: '', tag: '', category: '', sort: 'relevance' }
export const adminTabs = ['filters','editor','telegram','ai','stats','system','users','reports'] as const
export type AdminTab = typeof adminTabs[number]
export const titles: Record<FeedMode,string> = {
  feed:'Для тебя', recommended:'Для тебя', popular:'Популярное', latest:'Новое',
  collection:'Коллекция', favorites:'Избранное', history:'История', continue:'Продолжить', search:'Поиск'
}
export function searchPath(filters: Filters) {
  const params = new URLSearchParams()
  if (filters.strict) params.set('strict','true')
  for (const key of ['q','category','tag','sort'] as const) {
    const value = filters[key].trim()
    if (value && value !== emptyFilters[key]) params.set(key, value)
  }
  return params.size ? '/search?' + params : '/'
}
export function videoPath(id: number, shorts = false, seconds = 0) {
  const t = Number.isFinite(seconds) ? Math.floor(seconds) : 0
  return (shorts ? '/shorts/' : '/watch/') + id + (t > 0 ? '?t=' + t : '')
}
export type SearchMoment = {time:number; source:string; href:string}
export function searchMoment(video: VideoDto, shorts = false): SearchMoment | null {
  const {matchTimeSec: seconds, matchSource} = video
  if (seconds == null || !Number.isFinite(seconds) || seconds < 0) return null
  if (matchSource !== 'frame' && matchSource !== 'speech' && matchSource !== 'both') return null
  const source = {frame:'В кадре', speech:'В речи', both:'В кадре и речи'}[matchSource]
  // An explicit zero must override a previous viewing position, even in a new tab.
  const time = Number(seconds.toFixed(3))
  if (time >= 100000) return null
  return {time, source, href: videoPath(video.id, shorts) + '?t=' + time}
}
export function readRoute(url: URL) {
  const path = url.pathname.replace(/\/$/, '') || '/'
  const match = /^\/(watch|shorts)\/([1-9]\d*)$/.exec(path)
  if (match && Number.isSafeInteger(Number(match[2]))) {
    const value = url.searchParams.get('t')
    return { kind:'video', id:Number(match[2]), shorts:match[1] === 'shorts',
      time: value && /^\d{1,5}(?:\.\d{1,3})?$/.test(value) ? Number(value) : null } as const
  }
  if (path === '/admin' || path.startsWith('/admin/')) {
    return {kind:'admin', tab:adminTabs.find(tab => path === '/admin/' + tab) ?? 'filters'} as const
  }
  const collection = /^\/collections\/([1-9]\d*)$/.exec(path)
  if (collection && Number.isSafeInteger(Number(collection[1]))) return {
    kind:'collection',id:Number(collection[1]),resume:url.searchParams.get('resume')==='true'
  } as const
  if (path === '/collections' || path === '/interests') return {kind:'personal',dialog:path==='/collections'?'collections':'interests'} as const
  if (path === '/settings') return {kind:'settings'} as const
  if (path === '/search') {
    const param = (key: string) => url.searchParams.get(key)?.trim() ?? ''
    const sort = param('sort')
    return {kind:'search', filters:{q:param('q'), category:param('category'), tag:param('tag'),
      ...(param('strict') === 'true' ? {strict:true} : {}),
      sort:['latest','views','likes','oldest','rating'].includes(sort) ? sort : 'relevance'}} as const
  }
  const section = (['popular','latest','continue','favorites','history'] as const).find(item => path === '/' + item)
  if (section) return {kind:'section', section} as const
  return {kind:path === '/' ? 'home' : 'unknown'} as const
}
export function clock(seconds: number) {
  const value = Number.isFinite(seconds) ? Math.max(0, Math.floor(seconds)) : 0
  const pad = (n: number) => String(n).padStart(2,'0')
  const h = Math.floor(value/3600), m = Math.floor(value/60)%60
  return (h ? h + ':' + pad(m) : m) + ':' + pad(value%60)
}
export const count = (n: number) => n.toLocaleString('ru-RU', {notation: n > 9999 ? 'compact' : 'standard', maximumFractionDigits:1})
