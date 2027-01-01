import type { RefObject } from 'react'
import { ArrowRight, ChevronLeft, ChevronRight, RotateCw, X } from 'lucide-react'
import type { AuthResponse as Auth } from '../api/auth-api'
import type { Feed } from '../feed/useFeed'
import type { Playback } from '../playback/usePlayback'
import type { VideoActions } from '../feed/useVideoActions'
import type { StudioModel } from '../studio/useStudio'
import { Shell } from '../site/Shell'
import { Queue, Details } from '../site/Library'
import { emptyFilters, searchPath } from '../site/navigation'
import { AppleButton } from '../ui/Appearance'
import { AmbientLight, useGlass } from '../ui/Glass'
import { mediaUrl } from '../site/video'
import { Shorts } from '../playback/Shorts'
import { WatchVideo } from '../playback/WatchVideo'
import type { CollectionSelection, DialogMode, LoginIntent, Setter } from './types'
import type { createNavigation } from './navigationController'

type Navigation = ReturnType<typeof createNavigation>

type Props = {
  auth: Auth | null
  avatar: string | null
  feed: Feed
  playback: Playback
  actions: VideoActions
  studio: StudioModel
  navigation: Navigation
  collection: CollectionSelection | null
  cinema: boolean
  setCinema: Setter<boolean>
  autoNext: boolean
  setAutoNext: Setter<boolean>
  shortsMode: boolean
  setShortsMode: Setter<boolean>
  shortsFullscreen: boolean
  shortsPausedByUser: boolean
  setShortsPausedByUser: Setter<boolean>
  videoRef: RefObject<HTMLVideoElement | null>
  busy: boolean
  playerDisabled: boolean
  savingLater: boolean
  watchLater: () => Promise<void>
  share: () => void
  logout: () => void
  askLogin: (intent?: LoginIntent, path?: string) => void
  setDialog: Setter<DialogMode | null>
}

export function WatchScreen({
  auth, avatar, feed, playback, actions, studio, navigation, collection,
  cinema, setCinema, autoNext, setAutoNext, shortsMode, setShortsMode,
  shortsFullscreen, shortsPausedByUser, setShortsPausedByUser, videoRef, busy,
  playerDisabled, savingLater, watchLater, share, logout, askLogin, setDialog
}: Props) {
  const {
    selectedVideo, videos, selectedIndex, hasNext, missing, loadingFeed, feedError, feedMode,
    pageTitle, filters, editSearch, localDurations, listRef, loadMore, loadMoreError,
    cursor, loadingMore, moveSelection, searchCoverage
  } = feed
  const { showReportDialog, likeSelected, favoriteSelected, notInterestedSelected,
    removeSelectedFromHistory, openReport } = actions
  const { deleteSelectedVideo } = studio
  const { navigate, jumpTo, restoreTime, selectResult } = navigation
  const collect=()=>auth?setDialog('collect'):askLogin('collect')
  const goBack=()=>{if(selectedIndex>0)jumpTo(videos[selectedIndex-1],shortsMode,{replace:true,play:true})}
  const goForward=()=>moveSelection(1)
  const switchMode=()=>{if(selectedVideo)jumpTo(selectedVideo,!shortsMode);else setShortsMode(false)}
  const stepper=useGlass('selection')
  const retry=()=>navigate(location.pathname+location.search,true)
  const emptyView=<div className="empty-feed">
    <div className="empty-art"><img src="/mell-192.png" alt=""/></div>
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
      <AmbientLight poster={selectedVideo?.previewUrl ? mediaUrl(selectedVideo.previewUrl) : undefined}/>
      <Shell auth={auth} avatar={avatar} mode={feedMode} filters={filters} setFilters={editSearch}
        shorts={shortsMode} canSwitch={!!selectedVideo} toggleShorts={switchMode} navigate={navigate}
        install={()=>setDialog('install')} login={()=>askLogin()} logout={logout} shortcuts={()=>setDialog('shortcuts')} appearance={()=>setDialog('appearance')} about={()=>setDialog('about')}>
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
            {feedMode==='search' && !loadingFeed && searchCoverage && <p className="search-coverage" role="status">{searchCoverage==='EXTENDED' ? 'Поиск по метаданным и кадрам доступен.' : searchCoverage==='PARTIAL' ? 'Расширенный индекс пока неполный: показаны доступные совпадения.' : searchCoverage==='UNAVAILABLE' ? 'Поиск по кадрам временно недоступен. Результаты по подписи, категории и тегам остаются доступны.' : 'Сейчас поиск по подписи, категории и тегам. Поиск по кадрам не включён для этого запроса.'} <button type="button" className="reset-link" onClick={()=>navigate(searchPath(filters),true)}>Обновить</button></p>}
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
      </Shell>

    </>
  )
}
