import { useEffect, useRef, useState, lazy, Suspense } from 'react'
import { X } from 'lucide-react'
import { Collections, Interests } from './dialogs/Personal'
import { InstallDialog } from './dialogs/Install'
import { personalApi } from './api/personal'
import { OrganizeCollection } from './dialogs/OrganizeCollection'
import { emptyFilters, readRoute, titles, videoPath } from './site/navigation'
import { logoutUser, type AuthResponse as Auth } from './api/auth-api'
import { type DialogMode, type LoginIntent, type SavedPage, type CollectionSelection, type PendingTime } from './app/types'
import { readAuth, saveAuth } from './api/session'
import { isClosedAccess } from './api/access-mode'
import { readAutoNext, saveAutoNext } from './api/browser-storage'
import { ShareDialog } from './dialogs/Dialog'
import { canShare, smartTitle } from './site/video'
import { useStudio } from './studio/useStudio'
import { VideoDialogs } from './studio/VideoDialogs'
import { usePlayback } from './playback/usePlayback'
import { useVideoActions } from './feed/useVideoActions'
import { ReportDialog } from './dialogs/ReportDialog'
import { Onboarding } from './dialogs/Onboarding'
import { AccountDialogs } from './dialogs/AccountDialogs'
import { useUndo } from './app/useUndo'
import { useImpression } from './feed/useImpression'
import { usePlayerKeys } from './playback/usePlayerKeys'
import { useFeed } from './feed/useFeed'
import { useAccountForm } from './app/useAccountForm'
import { useAvatar } from './app/useAvatar'
import { createNavigation } from './app/navigationController'
import { WatchScreen } from './app/WatchScreen'

const Studio = lazy(() => import('./studio/Studio'))

export function App() {
  const [auth, setAuth] = useState<Auth | null>(() => readAuth())
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const [collection,setCollection] = useState<CollectionSelection | null>(null)
  const [savingLater,setSavingLater] = useState(false)
  const [dialog,setDialog] = useState<DialogMode | null>(null)
  const [cinema,setCinema] = useState(false)
  const [shareTime,setShareTime] = useState(0)
  const pendingAction = useRef<{id:number; intent:LoginIntent} | null>(null)
  const pendingTime = useRef<PendingTime | null>(null)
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
  const {avatar,updateAvatar} = useAvatar(auth)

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
    videos, setVideos, selectedId, setSelectedId, feedMode, setFeedMode,
    setLocalDurations, applyFilters, searchTimerRef, setMissing, loadingFeed,
    selectedVideoRef, feedModeRef, feedAbortRef, collectionVersion, selectedVideo,
    resetPagination, loadHome, selectVideo, moveSelection, moveShort, loadLatestVideos, hasNext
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
  useEffect(() => {
    if (isClosedAccess() && !auth) askLogin('section', location.pathname + location.search)
  }, [auth?.sessionKey])
  const studio = useStudio({
    auth, sessionKeyRef, adminActive, videos, setVideos, selectedVideo, setSelectedId, setDialog,
    busy, setBusy, error, setError, setMessage, collectionVersion, resetPagination,
    loadLatestVideos, showUndo, logout, navigate
  })
  const {
    setCatalog, setAdminPreview, setAdminUsers, setAdminReports, setStats, setSelectedVideos,
    setBulkFilterCategory, setBulkFilterTag, loadStats
  } = studio
  const actions = useVideoActions({
    auth, videos, setVideos, selectedId, setSelectedId, feedMode, setMessage, setError,
    setSelectedVideos, sessionKeyRef, collectionVersion, selectedVideo, selectVideo, loadStats,
    showUndo, askLogin
  })
  const { showReportDialog, setShowReportDialog, likeSelected, favoriteSelected } = actions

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
      if (!isClosedAccess()) void loadHome(null)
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
    const restore = () => { if (!isClosedAccess() || sessionKeyRef.current) restoreRoute.current() }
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
    if (!isClosedAccess()) void loadHome(null)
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

  const navigation = createNavigation({
    auth, feed, playback, studio, actions, studioOpen, dialog, shortsMode,
    videoRef, sessionKeyRef, adminActive, pendingTime, savedPages, restoreRoute, askLogin,
    setBusy, setStudioOpen, setDialog, setMessage, setError, setShortsMode,
    setShortsPausedByUser, setShortsFullscreen, setCollection
  })

  function navigate(path: string, replace = false) { navigation.navigate(path, replace) }
  function leaveSection() { navigation.leaveSection() }
  const { restoreTime, openVideo } = navigation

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

  if (isClosedAccess() && !auth) return <>
    <div className="empty-feed"><img src="/mell-192.png" width="96" height="96" alt="MellTok"/>
      <h2>MellTok — закрытая библиотека</h2><p>Войдите или зарегистрируйтесь по приглашению администратора.</p>
    </div>
    <AccountDialogs auth={null} avatar={null} updateAvatar={updateAvatar} busy={busy} message={message} error={error} setError={setError}
      dialog="login" autoNext={autoNext} setAutoNext={setAutoNext} closeDialog={()=>{}} form={form}/>
  </>

  return (
    <>
      {!studioOpen && <WatchScreen
        auth={auth} avatar={avatar} feed={feed} playback={playback} actions={actions} studio={studio} navigation={navigation}
        collection={collection} cinema={cinema} setCinema={setCinema} autoNext={autoNext} setAutoNext={setAutoNext}
        shortsMode={shortsMode} setShortsMode={setShortsMode} shortsFullscreen={shortsFullscreen}
        shortsPausedByUser={shortsPausedByUser} setShortsPausedByUser={setShortsPausedByUser}
        videoRef={videoRef} busy={busy} playerDisabled={playerDisabled} savingLater={savingLater}
        watchLater={watchLater} share={share} logout={logout} askLogin={askLogin} setDialog={setDialog}
      />}

      {undoToast && <div className="toast" role="status">{undoToast.message}<button onClick={()=>void runUndo()}>{undoToast.actionLabel}</button></div>}
      {!dialog && (error || (message && (selectedVideo || studioOpen)) || networkStatus.message) &&
        <div className={'toast'+(error?' warning':'')} role="status">{error || message || networkStatus.message}
          <button aria-label="Скрыть уведомление" onClick={()=>{setMessage('');setError('');setNetworkStatus(current=>({...current,message:''}))}}><X/></button>
        </div>}
      <AccountDialogs
        auth={auth} avatar={avatar} updateAvatar={updateAvatar} busy={busy} message={message} error={error} setError={setError} dialog={dialog}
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
