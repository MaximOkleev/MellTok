import type { RefObject } from 'react'
import type { AuthResponse as Auth } from '../api/auth-api'
import { readAuth } from '../api/session'
import { collectionPage } from '../api/personal'
import { getRecommendationPage } from '../api/recommendation-api'
import { getVideoFeed, getVideoById, type VideoDto as Video } from '../api/video-api'
import { isApiError } from '../api/errors'
import type { Feed } from '../feed/useFeed'
import type { Playback } from '../playback/usePlayback'
import type { StudioModel } from '../studio/useStudio'
import type { VideoActions } from '../feed/useVideoActions'
import { emptyFilters, readRoute, videoPath, type SearchMoment } from '../site/navigation'
import { canShare } from '../site/video'
import type { CollectionSelection, DialogMode, LoginIntent, PendingTime, SavedPage, Setter } from './types'

type Options = {
  auth: Auth | null
  feed: Feed
  playback: Playback
  studio: StudioModel
  actions: VideoActions
  studioOpen: boolean
  dialog: DialogMode | null
  shortsMode: boolean
  videoRef: RefObject<HTMLVideoElement | null>
  sessionKeyRef: RefObject<string | undefined>
  adminActive: RefObject<boolean>
  pendingTime: RefObject<PendingTime | null>
  savedPages: RefObject<Map<number, SavedPage>>
  restoreRoute: RefObject<() => void>
  askLogin: (intent?: LoginIntent, path?: string) => void
  setBusy: Setter<boolean>
  setStudioOpen: Setter<boolean>
  setDialog: Setter<DialogMode | null>
  setMessage: Setter<string>
  setError: Setter<string>
  setShortsMode: Setter<boolean>
  setShortsPausedByUser: Setter<boolean>
  setShortsFullscreen: Setter<boolean>
  setCollection: Setter<CollectionSelection | null>
}

export function createNavigation({
  auth, feed, playback, studio, actions, studioOpen, dialog, shortsMode,
  videoRef, sessionKeyRef, adminActive, pendingTime, savedPages, restoreRoute, askLogin,
  setBusy, setStudioOpen, setDialog, setMessage, setError, setShortsMode,
  setShortsPausedByUser, setShortsFullscreen, setCollection
}: Options) {
  const {
    selectedVideo, missing, videos, feedMode, filters, cursor, listRef, selectedVideoRef,
    playNextRef, selectVideo, loadVideoCollection, setVideos, setSelectedId, setMissing,
    searchTimerRef, feedAbortRef, resetPagination, setFeedMode, applyFilters, queueRef,
    setCursor, searchCoverage, setSearchCoverage, loadHome, loadFeed, loadLatestVideos, loadPopular, loadFavorites,
    loadHistory, loadContinueWatching
  } = feed
  const { flushCurrentVideo } = playback
  const {
    setAdminPreview, setSelectedVideos, setAdminIssue, loadAdminVideos, setContentTab,
    loadSystemDiagnostics, loadReports, loadUsers
  } = studio
  const { setShowReportDialog } = actions

  function rememberPage() {
    if(!selectedVideo || !canShare(selectedVideo) || studioOpen || dialog==='settings' || missing) return
    const key=performance.now()
    const path=location.pathname+location.search
    const saved=savedPages.current
    const current=readRoute(new URL(location.href))
    const savedFilters = current.kind==='search' ? current.filters : feedMode==='search' ? filters : emptyFilters
    saved.set(key,{path,sessionKey:auth?.sessionKey,mode:feedMode,filters:savedFilters,videos,id:selectedVideo.id,
      shorts:shortsMode,cursor,searchCoverage,time:videoRef.current?.currentTime || 0,scroll:listRef.current?.scrollTop || 0,top:window.scrollY})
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
      setSearchCoverage(saved.searchCoverage ?? null)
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

  return { navigate, leaveSection, restoreTime, jumpTo, selectResult, openVideo }
}
