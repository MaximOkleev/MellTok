import { useState } from 'react'
import { ArrowDown, ArrowUp, ChevronRight, FolderInput, ListVideo } from 'lucide-react'
import { personalApi, type Collection } from '../api/personal'
import type { VideoDto } from '../api/video-api'
import { getUserErrorMessage } from '../api/errors'
import { afterMove, reorderVideos } from '../feed/collection'
import type { Feed } from '../feed/useFeed'
import { caption } from '../site/video'
import { Dialog } from './Dialog'
import './personal.css'

type Props = {
  sessionKey:string
  collection:{id:number;name:string}
  feed:Feed
  close:()=>void
}

export function OrganizeCollection({sessionKey,collection,feed,close}:Props) {
  const {videos,selectedVideo,setVideos,setSelectedId,loadingMore,cursor,loadMore,loadMoreError}=feed
  const [moving,setMoving]=useState<VideoDto>()
  const [targets,setTargets]=useState<Collection[]>([])
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  const [notice,setNotice]=useState('')
  const [name,setName]=useState('')
  const api=personalApi(sessionKey)
  const version=feed.collectionVersion.current

  async function run(action:()=>Promise<void>){
    if(busy)return
    setBusy(true)
    setError('')
    setNotice('')
    try {await action()}
    catch(err){setError(getUserErrorMessage(err,'Не удалось изменить коллекцию. Попробуйте ещё раз.'))}
    finally {setBusy(false)}
  }

  async function order(video:VideoDto,direction:'up'|'down'){
    await api.order(collection.id,video.id,direction)
    if(version!==feed.collectionVersion.current)return
    setVideos(current=>reorderVideos(current,video.id,direction))
    setNotice(direction==='up'?'Видео перемещено выше':'Видео перемещено ниже')
  }

  async function chooseDestination(video:VideoDto){
    const rows=await api.collections(video.id)
    setTargets(rows.filter(row=>row.id!==collection.id))
    setMoving(video)
    setName('')
  }

  async function move(video:VideoDto,targetId:number,targetName:string){
    await api.move(collection.id,video.id,targetId)
    if(version!==feed.collectionVersion.current)return
    if(feed.selectedVideoRef.current?.id===video.id)setSelectedId(afterMove(feed.queueRef.current,video.id))
    setVideos(current=>current.filter(row=>row.id!==video.id))
    setMoving(undefined)
    setNotice('Видео перенесено в «'+targetName+'»')
  }

  async function createAndMove(video:VideoDto){
    const clean=name.trim()
    if(!clean)return
    const id=await api.create(clean)
    // Keep a newly created destination available for retry if the move fails.
    setTargets([{id,name:clean,count:0,watchLater:false,resumeVideoId:null,included:false}])
    await move(video,id,clean)
  }

  return <Dialog title={moving?'Куда перенести?':'Порядок видео'} close={close}>
    {moving ? <>
      <p className="organize-caption">{caption(moving)}</p>
      {targets.length ? <div className="personal-list">
        {targets.map(target=><div key={target.id}>
          <button className="personal-row" disabled={busy} onClick={()=>void run(()=>move(moving,target.id,target.name))}>
            <ListVideo/><span>{target.name}</span><small>{target.included?'Уже есть':target.count}</small><ChevronRight/>
          </button>
        </div>)}
      </div> : <form className="personal-form" onSubmit={event=>{event.preventDefault();void run(()=>createAndMove(moving))}}>
        <label>Новая коллекция<input maxLength={80} value={name} onChange={event=>setName(event.target.value)} disabled={busy}/></label>
        <button className="hot" disabled={busy||!name.trim()}>Создать и перенести</button>
      </form>}
      <button className="soft" disabled={busy} onClick={()=>{setMoving(undefined);setError('')}}>Назад</button>
    </> : <>
      <p className="organize-caption">{collection.name}</p>
      <div className="personal-list organize-list">
        {videos.map((video,index)=>{
          const label=caption(video)
          return <div key={video.id} aria-current={video.id===selectedVideo?.id?'true':undefined}>
            <span title={label}>{label}</span>
            <button className="icon-btn" title="Выше" aria-label={'Выше — '+label} disabled={busy||index===0}
              onClick={()=>void run(()=>order(video,'up'))}><ArrowUp/></button>
            <button className="icon-btn" title="Ниже" aria-label={'Ниже — '+label} disabled={busy||index===videos.length-1}
              onClick={()=>void run(()=>order(video,'down'))}><ArrowDown/></button>
            <button className="icon-btn" title="Перенести" aria-label={'Перенести — '+label} disabled={busy}
              onClick={()=>void run(()=>chooseDestination(video))}><FolderInput/></button>
          </div>
        })}
        {cursor && <button className="soft" disabled={busy||loadingMore}
          onClick={()=>void loadMore()}>{loadingMore?'Загрузка…':'Загрузить ещё'}</button>}
        {!videos.length&&!cursor&&<p>В коллекции больше нет видео.</p>}
      </div>
    </>}
    {error || loadMoreError ? <p role="alert">{error || loadMoreError}</p> :
      <p role="status">{busy?'Сохранение…':notice}</p>}
  </Dialog>
}
