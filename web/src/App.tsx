import { useEffect, useRef, useState, lazy, Suspense } from 'react'
import { ArrowRight, ChevronLeft, ChevronRight, RotateCw, X } from 'lucide-react'
import { Collections, Interests } from './dialogs/Personal'
import { InstallDialog } from './dialogs/Install'
import { collectionPage, personalApi } from './api/personal'
import { OrganizeCollection } from './dialogs/OrganizeCollection'
import { Shell } from './site/Shell'
import { Queue, Details } from './site/Library'
import { emptyFilters, readRoute, searchPath, titles, videoPath, type SearchMoment } from './site/navigation'
import { AppleButton } from './ui/Appearance'
import { AmbientLight, useGlass } from './ui/Glass'
import { getRecommendationPage } from './api/recommendation-api'
import { type VideoDto as Video, getVideoFeed, getVideoById } from './api/video-api'
import { logoutUser, type AuthResponse as Auth } from './api/auth-api'
import { type DialogMode, type LoginIntent, type SavedPage } from './app/types'
import { readAuth, saveAuth } from './api/session'
import { readAutoNext, saveAutoNext } from './api/browser-storage'
import { ShareDialog } from './dialogs/Dialog'
import { canShare, smartTitle, mediaUrl } from './site/video'
import { useStudio } from './studio/useStudio'
import { VideoDialogs } from './studio/VideoDialogs'
import { usePlayback } from './playback/usePlayback'
import { useVideoActions } from './feed/useVideoActions'
import { ReportDialog } from './dialogs/ReportDialog'
import { Onboarding } from './dialogs/Onboarding'
import { AccountDialogs } from './dialogs/AccountDialogs'
import { Shorts } from './playback/Shorts'
import { WatchVideo } from './playback/WatchVideo'
import { useUndo } from './app/useUndo'
import { useImpression } from './feed/useImpression'
import { usePlayerKeys } from './playback/usePlayerKeys'
import { useFeed } from './feed/useFeed'
import { isApiError } from './api/errors'
import { useAccountForm } from './app/useAccountForm'

const Studio = lazy(() => import('./studio/Studio'))

export function App() {
  const [auth, setAuth] = useState<Auth | null>(() => readAuth())
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const [collection,setCollection] = useState<{id:number;name:string;resume:boolean}|null>(null)
  const [savingLater,setSavingLater] = useState(false)
  const [dialog,setDialog] = useState<DialogMode | null>(null)
  const [cinema,setCinema] = useState(false)
  const [shareTime,setShareTime] = useState(0)
  const pendingAction = useRef<{id:number; intent:LoginIntent} | null>(null)
  const pendingTime = useRef<{id:number;time:number;play:boolean} | null>(null)
  const savedPages = useRef(new Map<number,SavedPage>())
  const restoreRoute = useRef<() => void>(()=>{})
  const adminActive = useRef(false)
  const [autoNext, setAutoNext] = useState(readAutoNext)
  const [studioOpen, setStudioOpen] = useState(false)
  const [shortsMode, setShortsMode] = useState(false)
  const [shortsFullscreen, setShortsFullscreen] = useState(false)
  const [shortsPausedByUser, setShortsPausedByUser] = useState(false)
  const [showOnboarding, setShowOnboarding] = useState(false)
  const videoRef = useRef<HTMLVideoElement | null>(null)
  const sessionKeyRef = useRef<string | undefined>(auth?.sessionKey)
  const shortsModeRef = useRef(false)

  sessionKeyRef.current = auth?.sessionKey

  const { undoToast, setUndoToast, showUndo, runUndo } = useUndo({ setMessage, setError })
  const feed = useFeed({
    auth, sessionKeyRef, busy, setBusy, setMessage, setError, shortsMode, shortsModeRef,
    setShortsFullscreen, setShortsPausedByUser, videoRef, navigate,
    beforeLoad: () => playback.flushCurrentVideo(),
    onReset: () => { setCatalog(null); setUndoToast(null) },
    onCollectionLoaded: () => setSelectedVideos([]),
    onLatest: () => { setBulkFilterCategory(''); setBulkFilterTag('') }
  })
  const {
    videos, setVideos, selectedId, setSelectedId, feedMode, setFeedMode, localDurations,
    setLocalDurations, filters, applyFilters, editSearch, searchTimerRef, missing, setMissing,
    loadingFeed, feedError, loadingMore, cursor, setCursor, loadMoreError, playNextRef,
    queueRef, listRef, selectedVideoRef, feedModeRef, feedAbortRef,
    collectionVersion, selectedVideo, selectedIndex, resetPagination, loadVideoCollection,
    loadMore, loadHome, loadFeed, selectVideo, moveSelection, moveShort, loadFavorites,
    loadPopular, loadHistory, loadContinueWatching, loadLatestVideos, pageTitle, hasNext
  } = feed
  const playback = usePlayback({
    auth, setVideos, setMessage, setError, shortsMode, setShortsFullscreen, videoRef,
    selectedVideoRef, sessionKeyRef, feedModeRef, collectionId:collection?.id,
    onComplete: () => {
      if (autoNext && hasNext) moveSelection(1)
      else if (shortsMode) setShortsPausedByUser(true)
    }
  })
  const { networkStatus, setNetworkStatus, flushCurrentVideo } = playback
  const { form, askLogin, closeDialog } = useAccountForm({
    auth, setAuth, sessionKeyRef, busy, setBusy, setMessage, setError, setDialog, searchTimerRef,
    leaveSection, logout, onSignedIn
  })
  const studio = useStudio({
    auth, sessionKeyRef, adminActive, videos, setVideos, selectedVideo, setSelectedId, setDialog,
    busy, setBusy, error, setError, setMessage, collectionVersion, resetPagination,
    loadLatestVideos, showUndo, logout, navigate
  })
  const {
    setCatalog, setAdminPreview, setAdminUsers, setAdminReports, setStats, setSelectedVideos,
    setAdminIssue, setContentTab, setBulkFilterCategory, setBulkFilterTag, loadReports, loadUsers,
    loadStats, loadSystemDiagnostics, loadAdminVideos, deleteSelectedVideo
  } = studio
  const actions = useVideoActions({
    auth, videos, setVideos, selectedId, setSelectedId, feedMode, setMessage, setError,
    setSelectedVideos, sessionKeyRef, collectionVersion, selectedVideo, selectVideo, loadStats,
    showUndo, askLogin
  })
  const { showReportDialog, setShowReportDialog, likeSelected, favoriteSelected, notInterestedSelected,
    removeSelectedFromHistory, openReport } = actions

  useEffect(() => {
    const handleAuthExpired = (event: Event) => {
      const sessionKey = (event as CustomEvent<{ sessionKey?: string }>).detail?.sessionKey
      if (!sessionKey || sessionKey !== sessionKeyRef.current) return
      videoRef.current?.pause()
      playback.clearSamples()
      sessionKeyRef.current = undefined
      saveAuth(null)
      try { localStorage.setItem('melltok_offline_lock', String(Date.now())) } catch { /* Storage blocked */ }
      setAuth(null)
      clearPersonalFeed()
      void loadHome(null)
      setError('Сессия истекла. Войдите снова.')
    }

    window.addEventListener('melltok:auth-expired', handleAuthExpired)
    return () => window.removeEventListener('melltok:auth-expired', handleAuthExpired)
  }, [])
  useEffect(() => {
    if (!auth?.expiresAt) return
    const expires = auth.expiresAt * 1000
    let timer: number
    const check = () => {
      window.clearTimeout(timer)
      const delay = expires - Date.now()
      if (delay > 0) timer = window.setTimeout(check, Math.min(delay, 2_147_483_647))
      else window.dispatchEvent(new CustomEvent('melltok:auth-expired', { detail: { sessionKey: auth.sessionKey } }))
    }
    check()
    document.addEventListener('visibilitychange', check)
    return () => {
      window.clearTimeout(timer)
      document.removeEventListener('visibilitychange', check)
    }
  }, [auth])
  shortsModeRef.current = shortsMode

  useEffect(() => {
    window.history.scrollRestoration = 'manual'
    const restore = () => restoreRoute.current()
    window.addEventListener('popstate',restore)
    restore()
    return () => window.removeEventListener('popstate',restore)
  }, [])

  useEffect(() => {
    saveAutoNext(autoNext)
  }, [autoNext])

  const playerDisabled = !!dialog || studioOpen || showOnboarding
  usePlayerKeys({
    videoRef, disabled: playerDisabled, shortsMode, shortsFullscreen, setShortsFullscreen,
    setShortsPausedByUser, setCinema, moveShort, playback, actions
  })
  useImpression({ videoRef, feed, auth, shortsMode, disabled: playerDisabled || showReportDialog })

  function clearPersonalFeed(): void {
    savedPages.current.clear()
    setCollection(null)
    setBusy(false)
    pendingAction.current=null
    pendingTime.current=null
    setAdminPreview(null)
    setAdminReports([])
    setAdminUsers([])
    setDialog(null)
    setShortsMode(false)
    setMissing(false)
    adminActive.current = false
    window.history.replaceState(null,'','/')
    feedAbortRef.current?.abort()
    resetPagination()
    setFeedMode('feed')
    applyFilters(emptyFilters)
    setVideos([])
    setSelectedId(null)
    setSelectedVideos([])
    setShowOnboarding(false)
    setShowReportDialog(false)
    setStudioOpen(false)
    setStats(null)
    setShortsFullscreen(false)
  }

  async function onSignedIn(nextAuth: Auth, intent: LoginIntent, path: string, register: boolean) {
    flushCurrentVideo()
    selectedVideoRef.current = null
    clearPersonalFeed()
    sessionKeyRef.current = nextAuth.sessionKey
    setAuth(nextAuth)
    saveAuth(nextAuth)
    const video=selectedVideo
    if(intent==='section') {
      window.history.replaceState(null,'',path)
      // Route handlers use the newly rendered account.
      requestAnimationFrame(()=>restoreRoute.current())
    } else if(video && intent!=='profile') {
      const time=videoRef.current?.currentTime || 0
      pendingAction.current={id:video.id,intent}
      window.history.replaceState(null,'',videoPath(video.id,shortsMode))
      await openVideo(video.id,shortsMode,time,nextAuth.sessionKey)
    } else await loadHome(nextAuth.sessionKey)
    if (register) setShowOnboarding(true)
  }

  async function logout(): Promise<void> {
    const key = sessionKeyRef.current
    // DELETE /me already revoked all sessions and cleared the cookie.
    if (key) {
      flushCurrentVideo()
      try {
        await logoutUser(key)
      } catch {
        if (key !== sessionKeyRef.current) return
        setError('Не удалось выйти из аккаунта. Проверьте соединение и повторите попытку.')
        return
      }
      if (key !== sessionKeyRef.current) return
    }

    sessionKeyRef.current = undefined
    saveAuth(null)
    try { localStorage.setItem('melltok_offline_lock', String(Date.now())) } catch { /* Storage blocked */ }
    setAuth(null)
    clearPersonalFeed()
    playback.clearSamples()
    if (key) setMessage('Сеанс завершён.')
    setError('')
    void loadHome(null)
  }

  useEffect(()=>{
    const pending=pendingAction.current
    if(!pending || !auth || loadingFeed || dialog || !selectedVideo || pending.id!==selectedVideo.id)return
    pendingAction.current=null
    if(pending.intent==='favorite' && !selectedVideo.favoriteByMe)void favoriteSelected()
    if(pending.intent==='like' && !selectedVideo.likedByMe)void likeSelected()
    if(pending.intent==='collect')setDialog('collect')
    if(pending.intent==='watchLater')void watchLater()
    if(pending.intent==='report')setShowReportDialog(true)
    if(pending.intent==='hide')setMessage('Теперь можно скрыть ролик в меню дополнительных действий.')
  },[auth,loadingFeed,dialog,selectedVideo?.id])

  async function watchLater(){
    if(!auth){askLogin('watchLater');return}
    if(!selectedVideo || savingLater)return
    setSavingLater(true)
    try {
      const id=await personalApi(auth.sessionKey).watchLater(selectedVideo.id)
      if(sessionKeyRef.current!==auth.sessionKey)return
      showUndo('Видео в «Посмотреть позже»',()=>{
        if(sessionKeyRef.current===auth.sessionKey)navigate('/collections/'+id)
      },'Открыть')
    }catch{
      if(sessionKeyRef.current===auth.sessionKey)setError('Не удалось добавить видео в «Посмотреть позже». Попробуйте ещё раз.')
    }finally{
      setSavingLater(false)
    }
  }

  function share(){
    if(!selectedVideo || !canShare(selectedVideo)) return
    setShareTime(Math.floor(videoRef.current?.currentTime || 0))
    setDialog('share')
  }

  function rememberPage() {
    if(!selectedVideo || !canShare(selectedVideo) || studioOpen || dialog==='settings' || missing) return
    const key=performance.now()
    const path=location.pathname+location.search
    const saved=savedPages.current
    const current=readRoute(new URL(location.href))
    const savedFilters = current.kind==='search' ? current.filters : feedMode==='search' ? filters : emptyFilters
    saved.set(key,{path,sessionKey:auth?.sessionKey,mode:feedMode,filters:savedFilters,videos,id:selectedVideo.id,
      shorts:shortsMode,cursor,time:videoRef.current?.currentTime || 0,scroll:listRef.current?.scrollTop || 0,top:window.scrollY})
    if(saved.size>12) saved.delete(saved.keys().next().value!)
    window.history.replaceState({...window.history.state,key},'',path)
  }

  function restoreTime(player: HTMLVideoElement, id: number){
    const pending=pendingTime.current
    if(!pending || pending.id!==id || player.readyState<1) return false
    const duration = Number.isFinite(player.duration) ? player.duration : selectedVideoRef.current?.durationSec
    if(!duration && pending.time>0)return true
    pendingTime.current=null
    if(duration) player.currentTime=Math.max(0,Math.min(pending.time,duration-0.1))
    if(pending.play && !document.hidden) void player.play().catch(()=>undefined)
    return true
  }

  function jumpTo(video: Video, shorts: boolean, {replace=false, play=false, moment=null}: {
    replace?: boolean; play?: boolean; moment?: SearchMoment | null
  } = {}) {
    const path=moment?.href ?? videoPath(video.id,shorts)
    if(canShare(video) && path!==location.pathname+location.search){
      if(replace) window.history.replaceState(null,'',path)
      else {
        rememberPage()
        window.history.pushState(null,'',path)
      }
    }
    const active=videoRef.current
    const same=video.id===selectedVideo?.id
    if(moment) {
      pendingTime.current={id:video.id,time:moment.time,play}
      if(same && active && shorts===shortsMode) restoreTime(active,video.id)
    } else if(same && shorts!==shortsMode && active) {
      pendingTime.current={id:video.id,time:active.currentTime,play:!active.paused}
      flushCurrentVideo()
    }
    if(!same) {
      if(!moment) pendingTime.current=null
      if(play && !shorts && !moment) playNextRef.current=video.id
      selectVideo(video.id)
    }
    setShortsPausedByUser(false)
    setShortsMode(shorts)
    setShortsFullscreen(false)
    if(!shorts) window.scrollTo(0,0)
  }

  function selectResult(video:Video, moment:SearchMoment|null) {
    jumpTo(video,shortsMode,{play:true,moment})
  }

  async function openVideo(id:number, shorts:boolean, time:number|null, sessionKey=sessionKeyRef.current) {
    setShortsMode(shorts)
    setShortsPausedByUser(false)
    pendingTime.current=time==null?null:{id,time,play:shorts}
    await loadVideoCollection(async options=>{
      let video:Video
      try {
        video=await getVideoById(id,options)
      } catch(err) {
        if(!options.signal.aborted){
          setVideos([])
          setSelectedId(null)
          setMissing(isApiError(err) && (err.status === 404 || err.status === 410))
        }
        throw err
      }
      // A failure in the surrounding feed must not prevent a direct link from opening.
      try {
        if(sessionKey){
          const page=await getRecommendationPage(options)
          return {items:[video,...page.items.filter(v=>v.id!==id)],cursor:page.hasMore
              ? {kind:'recommended',sessionId:page.sessionId,page:1} : null}
        }
        const items=await getVideoFeed(20,options)
        return {items:[video,...items.filter(v=>v.id!==id)],cursor:items.length===20?{kind:'latest',page:0}:null}
      }catch(err){
        if(options.signal.aborted)throw err
        return [video]
      }
    },sessionKey?'recommended':'feed','Видео недоступно.',sessionKey)
    // Forward navigation can reuse an already loaded player without a new metadata event.
    if(time!=null && selectedVideoRef.current?.id===id && videoRef.current) restoreTime(videoRef.current,id)
  }

  function leaveSection(){
    if(window.history.state?.overlay) window.history.back()
    else navigate('/',true)
  }

  function navigate(path:string, replace=false) {
    window.clearTimeout(searchTimerRef.current)
    const route=readRoute(new URL(path,location.origin))
    const restricted=route.kind==='personal'||route.kind==='collection'||route.kind==='admin'||route.kind==='settings'||(route.kind==='section'&&['history','favorites','continue'].includes(route.section))
    if(restricted&&!sessionKeyRef.current){askLogin('section',path);return}
    const overlay=route.kind==='personal'||route.kind==='admin'||route.kind==='settings'
    if(!replace && path!==location.pathname+location.search && !(adminActive.current && route.kind==='admin')) {
      rememberPage()
      window.history.pushState(overlay?{overlay:true}:null,'',path)
    }else window.history.replaceState(overlay && window.history.state?.overlay ? {overlay:true}:null,'',path)
    window.scrollTo(0,0)
    restoreRoute.current()
  }

  restoreRoute.current=()=>{
    window.clearTimeout(searchTimerRef.current)
    const route=readRoute(new URL(location.href))
    const saved=savedPages.current.get(window.history.state?.key)
    const sessionKey=sessionKeyRef.current
    const isAdmin=readAuth()?.role==='ADMIN'
    const wasAdmin=adminActive.current
    adminActive.current=route.kind==='admin' && isAdmin
    setStudioOpen(false)
    setAdminPreview(null)
    setShowReportDialog(false)
    setShortsFullscreen(false)
    setDialog(null)
    setMissing(false)
    setMessage('')
    setError('')
    if(wasAdmin && !adminActive.current){
      setVideos([])
      setSelectedId(null)
      setSelectedVideos([])
    }
    if(saved && saved.mode!=='collection' && saved.sessionKey===sessionKey && saved.path===location.pathname+location.search && !wasAdmin) {
      flushCurrentVideo()
      resetPagination()
      feedAbortRef.current?.abort()
      setBusy(false)
      setFeedMode(saved.mode)
      applyFilters(saved.filters)
      setShortsMode(saved.shorts)
      setShortsPausedByUser(false)
      const latest=new Map(queueRef.current.map(item=>[item.id,item]))
      // A moment belongs to the saved query, even if a newer query found the same video.
      setVideos(saved.videos.map(item=>{
        const current=latest.get(item.id) ?? item
        if(current.matchTimeSec===item.matchTimeSec && current.matchSource===item.matchSource) return current
        return {...current,matchTimeSec:item.matchTimeSec,matchSource:item.matchSource}
      }))
      setCursor(saved.cursor)
      setSelectedId(saved.id)
      pendingTime.current={id:saved.id,time:saved.time,play:saved.shorts}
      requestAnimationFrame(()=>{
        if(listRef.current)listRef.current.scrollTop=saved.scroll
        window.scrollTo(0,saved.top)
        if(videoRef.current)restoreTime(videoRef.current,saved.id)
      })
      return
    }
    if(route.kind==='admin' && isAdmin) {
      if(!wasAdmin) {
        flushCurrentVideo()
        feedAbortRef.current?.abort()
        resetPagination()
        setShortsMode(false)
        setAdminIssue('')
        void loadAdminVideos('')
      }
      setStudioOpen(true)
      setContentTab(route.tab)
      if(route.tab==='telegram') void studio.telegram.checkTelegramImporter()
      if(route.tab==='system') void loadSystemDiagnostics()
      if(route.tab==='reports') void loadReports()
      if(route.tab==='users') void loadUsers()
      return
    }
    if(route.kind==='personal' && sessionKey){
      if(wasAdmin || !queueRef.current.length)void loadHome()
      setDialog(route.dialog)
      return
    }
    if(route.kind==='settings' && sessionKey) {
      if(wasAdmin || !queueRef.current.length)void loadHome()
      setDialog('settings')
      return
    }
    if(route.kind==='video') {
      void openVideo(route.id,route.shorts,route.time)
      return
    }
    setShortsMode(false)
    pendingTime.current=null
    if(route.kind==='collection' && sessionKey){
      setCollection(null)
      void loadVideoCollection(async options=>{
        const page=await collectionPage(route.id,options,undefined,route.resume)
        if(!options.signal.aborted && sessionKey===sessionKeyRef.current) {
          const first=page.items[0]
          const resume=route.resume && first?.id===page.resumeVideoId && page.resumeVideoId!=null
          setCollection({id:route.id,name:page.name,resume})
          if(resume) pendingTime.current={id:first.id,time:first.completed?0:first.progressSec??0,play:true}
        }
        return {items:page.items,cursor:page.nextCursor?{kind:'collection',id:route.id,page:page.nextCursor}:null}
      },'collection','В коллекции пока нет доступных видео.')
      return
    }
    if(route.kind==='search') {applyFilters(route.filters);void loadFeed(route.filters);return}
    if(route.kind==='section'){
      if(route.section==='latest'){void loadLatestVideos();return}
      if(route.section==='popular'){void loadPopular();return}
      if(sessionKey) {
        if(route.section==='favorites')void loadFavorites()
        if(route.section==='history')void loadHistory()
        if(route.section==='continue')void loadContinueWatching()
        return
      }
    }
    if(route.kind!=='home') {
      const path=location.pathname+location.search
      window.history.replaceState(null,'','/')
      if(!sessionKey && route.kind!=='unknown')askLogin('section',path)
    }
    void loadHome()
  }

  useEffect(()=>{
    // Reopening a collection can keep the current player mounted.
    if(!loadingFeed && feedMode==='collection' && collection?.resume && selectedVideo && videoRef.current) {
      restoreTime(videoRef.current,selectedVideo.id)
    }
  },[collection,loadingFeed,feedMode])

  useEffect(()=>{
    if(dialog || showOnboarding || showReportDialog || studioOpen){
      videoRef.current?.pause()
      window.clearTimeout(searchTimerRef.current)
    }
  },[dialog,showOnboarding,showReportDialog,studioOpen])

  useEffect(()=>{
    const route=readRoute(new URL(location.href))
    if(selectedVideo && !loadingFeed && route.kind==='video' && route.id!==selectedVideo.id && canShare(selectedVideo)){
      window.history.replaceState(null,'',videoPath(selectedVideo.id,shortsMode))
    }
    document.title=studioOpen?'Управление · MellTok':dialog==='settings'?'Настройки · MellTok':
      (selectedVideo && route.kind==='video'?smartTitle(selectedVideo):titles[feedMode])+' · MellTok'
  },[selectedVideo?.id,loadingFeed,feedMode,shortsMode,studioOpen,dialog])

  useEffect(()=>{
    if(!message && !error) return
    const id=window.setTimeout(()=>{setMessage('');setError('')},6000)
    return ()=>window.clearTimeout(id)
  },[message,error])

  const collect=()=>auth?setDialog('collect'):askLogin('collect')
  const goBack=()=>{if(selectedIndex>0)jumpTo(videos[selectedIndex-1],shortsMode,{replace:true,play:true})}
  const goForward=()=>moveSelection(1)
  const switchMode=()=>{if(selectedVideo)jumpTo(selectedVideo,!shortsMode);else setShortsMode(false)}
  const stepper=useGlass('selection')
  const retry=()=>navigate(location.pathname+location.search,true)
  const emptyView=<div className="empty-feed">
    <div className="empty-art"><img src="/mell.svg" alt=""/></div>
    <h2 aria-live="polite">{loadingFeed?'Загружаем видео…':missing?'Видео недоступно':feedError?'Не удалось загрузить видео':
      feedMode==='search'?'Ничего не найдено':feedMode==='favorites'?'В избранном пока пусто':
      feedMode==='collection'?'В коллекции пока нет доступных видео':feedMode==='history'?'История пуста':feedMode==='continue'?'Нет незавершённых видео':feedMode==='recommended'?'Вы посмотрели все рекомендации':'Здесь появятся видео'}</h2>
    {!loadingFeed&&<><p>{missing?'Возможно, ролик удалён или скрыт.':feedError || (feedMode==='search'?'Попробуйте другой запрос или сбросьте фильтры.':
        feedMode==='favorites'?'Сохраняйте понравившиеся ролики с помощью закладки.':
        feedMode==='feed'?'Загляните сюда чуть позже.':'Выберите другую подборку для просмотра.')}</p>
      <AppleButton className="hot" onClick={()=>missing?navigate('/'):feedError?retry():feedMode==='feed'&&auth?.role==='ADMIN'?navigate('/admin/telegram'):
        feedMode==='recommended'?navigate('/popular'):navigate('/')}>
        {missing?'К ленте':feedError?'Повторить':feedMode==='search'?'Сбросить фильтры':feedMode==='recommended'?'К популярному':feedMode==='feed'?'Обновить':'На главную'}</AppleButton>
    </>}
  </div>

  return (
    <>
      {!studioOpen && <AmbientLight poster={selectedVideo?.previewUrl ? mediaUrl(selectedVideo.previewUrl) : undefined}/>}
      {!studioOpen && <Shell auth={auth} mode={feedMode} filters={filters} setFilters={editSearch}
        shorts={shortsMode} canSwitch={!!selectedVideo} toggleShorts={switchMode} navigate={navigate}
        install={()=>setDialog('install')} login={()=>askLogin()} logout={logout} shortcuts={()=>setDialog('shortcuts')} appearance={()=>setDialog('appearance')}>
        <main className={'watch-area'+(cinema&&!shortsMode?' theater':'')+(shortsMode?' is-shorts':'')}>
          <div className="now">
            <div className="section-head">
              <h2>{shortsMode?'Shorts':missing?'Видео':feedMode==='collection'?collection?.name||pageTitle:pageTitle}</h2>
              {feedMode==='collection' && collection?.resume ? <button className="reset-link" onClick={()=>navigate('/collections/'+collection.id)}>С начала</button> :
              feedMode==='collection' ? <button className="reset-link" onClick={()=>navigate('/collections')}>Коллекции</button> :
              feedMode==='search' ? <button className="reset-link" onClick={()=>navigate('/')}>Сбросить <X/></button> :
                <AppleButton className="refresh" title="Обновить ленту" aria-label="Обновить ленту" onClick={()=>navigate(feedMode==='recommended'||feedMode==='feed'?'/':'/'+feedMode)} disabled={busy}><RotateCw/></AppleButton>}
              {!shortsMode && selectedVideo && <div className="stepper" ref={stepper}>
                <span>{selectedIndex+1} <i>/</i> {videos.length}</span>
                <AppleButton onClick={goBack} disabled={selectedIndex<1} aria-label="Предыдущее видео"><ChevronLeft/></AppleButton>
                <AppleButton onClick={goForward} disabled={!hasNext} aria-label="Следующий ролик"><ChevronRight/></AppleButton>
              </div>}
            </div>
            {shortsMode ? (
              <Shorts collect={collect} watchLater={watchLater} savingLater={savingLater}
                busy={busy} shortsFullscreen={shortsFullscreen} shortsPausedByUser={shortsPausedByUser}
                setShortsPausedByUser={setShortsPausedByUser} videoRef={videoRef} share={share} restoreTime={restoreTime}
                navigate={navigate} emptyView={emptyView} playback={playback} actions={actions}
                pausedByOverlay={playerDisabled || showReportDialog} feed={feed}
              />
            ) : selectedVideo ? <>
              <WatchVideo
                cinema={cinema} setCinema={setCinema} videoRef={videoRef} restoreTime={restoreTime}
                goForward={goForward} playback={playback} feed={feed} pausedByOverlay={playerDisabled || showReportDialog}
              />
              <Details collect={collect} key={'details'+selectedVideo.id} video={selectedVideo} mode={feedMode} select={selectResult} admin={auth?.role==='ADMIN'}
                watchLater={watchLater} savingLater={savingLater}
                like={()=>void likeSelected()} save={()=>void favoriteSelected()} share={share} hide={()=>void notInterestedSelected()}
                remove={()=>void removeSelectedFromHistory()} report={openReport} destroy={()=>void deleteSelectedVideo()}
                edit={()=>setDialog('edit')} filter={(key,value)=>navigate(searchPath({...emptyFilters,[key]:value}))}/>
            </> : emptyView}
          </div>
          <Queue videos={videos} id={selectedVideo?.id} durations={localDurations} list={listRef} auto={autoNext}
            organize={auth && feedMode==='collection' && collection && selectedVideo ? ()=>setDialog('organize') : undefined}
            mode={feedMode} shorts={shortsMode} toggle={()=>setAutoNext(!autoNext)} select={selectResult}
            scroll={()=>{if(!loadMoreError)void loadMore()}}>
            {loadMoreError && <p role="alert">{loadMoreError}</p>}
            {cursor && <AppleButton className="soft load-more" onClick={()=>void loadMore()} disabled={busy || loadingMore}>
              {loadingMore?'Загрузка…':loadMoreError?'Повторить загрузку':'Загрузить ещё'}</AppleButton>}
            {!busy && !cursor && videos.length>0 && feedMode==='recommended' &&
              <AppleButton className="soft load-more" onClick={()=>navigate('/popular')}>Открыть популярное <ArrowRight/></AppleButton>}
          </Queue>
        </main>
      </Shell>}

      {undoToast && <div className="toast" role="status">{undoToast.message}<button onClick={()=>void runUndo()}>{undoToast.actionLabel}</button></div>}
      {!dialog && (error || (message && (selectedVideo || studioOpen)) || networkStatus.message) &&
        <div className={'toast'+(error?' warning':'')} role="status">{error || message || networkStatus.message}
          <button aria-label="Скрыть уведомление" onClick={()=>{setMessage('');setError('');setNetworkStatus(current=>({...current,message:''}))}}><X/></button>
        </div>}
      <AccountDialogs
        auth={auth} busy={busy} message={message} error={error} setError={setError} dialog={dialog}
        autoNext={autoNext} setAutoNext={setAutoNext} closeDialog={closeDialog} form={form}
      />
      {dialog==='install' && <InstallDialog close={closeDialog}/>}
      {dialog==='interests' && auth && <Interests key={auth.sessionKey} sessionKey={auth.sessionKey}
        close={leaveSection} saved={()=>{if(sessionKeyRef.current===auth.sessionKey)navigate('/',true)}}/>}
      {(dialog==='collections'||dialog==='collect') && auth &&
        <Collections key={auth.sessionKey} sessionKey={auth.sessionKey}
          videoId={dialog==='collect'?selectedVideo?.id:undefined}
          close={dialog==='collections'?leaveSection:closeDialog} open={(id,resume)=>navigate('/collections/'+id+(resume?'?resume=true':''),true)}
          changed={(id,name)=>{
            if(sessionKeyRef.current!==auth.sessionKey)return
            if(feedMode==='collection' && collection?.id===id)navigate(name?'/collections/'+id:'/',true)
          }}/>}
      {dialog==='organize' && auth && collection && feedMode==='collection' &&
        <OrganizeCollection sessionKey={auth.sessionKey} collection={collection} feed={feed} close={closeDialog}/>}
      {dialog==='share' && selectedVideo && <ShareDialog id={selectedVideo.id} seconds={shareTime} close={closeDialog}/>}
      <VideoDialogs
        studio={studio} dialog={dialog} auth={auth} busy={busy} error={error} message={message}
        closeDialog={closeDialog} studioOpen={studioOpen}
      />
      {showOnboarding && <Onboarding
        auth={auth} videos={videos} setVideos={setVideos} busy={busy} setBusy={setBusy} setMessage={setMessage}
        setError={setError} setLocalDurations={setLocalDurations} setShowOnboarding={setShowOnboarding}
        loadHome={loadHome}
      />}
      {showReportDialog && <ReportDialog actions={actions} selectedVideo={selectedVideo}/>}

      {auth?.role === 'ADMIN' && studioOpen && (
        <Suspense fallback={<p role="status">Загружаем контент-центр…</p>}>
          <Studio studio={studio} navigate={navigate} leaveSection={leaveSection}/>
        </Suspense>
      )}

    </>
  )
}
