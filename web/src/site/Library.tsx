import { useEffect, useRef, useState, type RefObject } from 'react'
import { ArrowUpRight, Bookmark, Check, ChevronRight, Clock3, Copy, Ellipsis, Eye, Flag, Heart, History, ListVideo,
  Pencil, Play, Share2, ThumbsDown, Trash2, X } from 'lucide-react'
import { apiUrl } from '../api/client'
import type { VideoDto } from '../api/video-api'
import { clock, count, videoPath, type FeedMode } from './navigation'
import { AppleButton } from '../ui/Appearance'
import { GlassMenu, GlassSwitch, useGlass } from '../ui/Glass'

export function Dialog({title,close,children}:{title:string;close:()=>void;children:React.ReactNode}){
  const dialog=useRef<HTMLDialogElement>(null)
  useEffect(()=>{
    const el=dialog.current!
    el.showModal()
    return ()=>el.close()
  },[])
  return <dialog className="site-dialog" ref={dialog} aria-label={title} onCancel={e=>{e.preventDefault();close()}}
    onClick={e=>{if(e.target===dialog.current) close()}}>
    <div><div className="dialog-head"><h2>{title}</h2><button className="icon-btn" onClick={close} aria-label="Закрыть"><X/></button></div>
      {children}</div>
  </dialog>
}

export function ShareDialog({id,seconds,close}:{id:number;seconds:number;close:()=>void}){
  const [timed,setTimed]=useState(false)
  const [result,setResult]=useState('')
  const field=useRef<HTMLInputElement>(null)
  const link=location.origin+videoPath(id,false,timed?seconds:0)
  async function copy(){
    try{await navigator.clipboard.writeText(link);setResult('Ссылка скопирована')}
    catch{field.current?.select();setResult('Скопируйте выделенную ссылку вручную')}
  }
  return <Dialog title="Поделиться" close={close}>
    <input aria-label="Ссылка на видео" value={link} ref={field} readOnly onFocus={e=>e.target.select()}/>
    {seconds>0 && <GlassSwitch label={'Начать с '+clock(seconds)} checked={timed}
      toggle={()=>{setTimed(!timed);setResult('')}}/>}
    <AppleButton className="hot" onClick={()=>void copy()}><Copy/>Скопировать ссылку</AppleButton>
    {result && <p role="status">{result}</p>}
  </Dialog>
}

export function canShare(video:VideoDto) {
  return video.status==='ACTIVE' && video.processingStatus==='READY' && video.url.startsWith('/api/videos/')
}

export function caption(v:VideoDto){
  return v.caption?.trim() || 'Видео №' + (v.telegramMessageId ?? v.id)
}

export function CoverStamp({duration,active=false}:{duration?:number|null;active?:boolean}){
  const seconds=Math.floor(duration || 0)
  if(!active && seconds<=0) return null
  return <span className="cover-stamp">
    {active ? <span className="wave" aria-hidden="true"><i/><i/><i/><i/></span> : <Clock3 aria-hidden="true"/>}
    {seconds>0 && <time dateTime={'PT'+seconds+'S'}>{clock(seconds)}</time>}
  </span>
}

type QueueProps = {
  videos:VideoDto[]; id?:number; durations:Record<number,number>; list:RefObject<HTMLDivElement|null>
  auto:boolean; toggle:()=>void; select:(id:number)=>void; scroll:()=>void; children:React.ReactNode
}
export function Queue({videos,id,durations,list,auto,toggle,select,scroll,children}:QueueProps){
  const selection=useGlass('selection')
  const end = useRef<HTMLDivElement>(null)
  const onReachEnd = useRef(scroll)
  onReachEnd.current = scroll
  useEffect(()=>{
    const node = end.current
    if(!node || !videos.length)return
    const observer = new IntersectionObserver(([entry])=>{
      if(entry.isIntersecting && window.matchMedia('(max-width: 900px)').matches)onReachEnd.current()
    },{rootMargin:'0px 0px 180px'})
    observer.observe(node)
    return ()=>observer.disconnect()
  },[videos.length])
  useEffect(()=>{
    const element=list.current, card=element?.querySelector<HTMLElement>('[aria-current="true"]')
    if(!element || !card)return
    const delta=card.getBoundingClientRect().top-element.getBoundingClientRect().top
    if(delta<0 || delta+card.offsetHeight>element.clientHeight)element.scrollTop+=delta-8
  },[id,list])
  return <aside className="queue" aria-label="Очередь">
    <div className="section-head"><h2>Дальше</h2>
      <GlassSwitch label="Автопереход" checked={auto} toggle={toggle}/></div>
    <div className="video-list" ref={list} onScroll={e=>{
      const el=e.currentTarget
      if(el.scrollTop>0 && el.scrollHeight-el.scrollTop-el.clientHeight<180)scroll()
    }}>
      {videos.map(v=>{
        const active=id===v.id
        const duration=v.durationSec || durations[v.id]
        const title=caption(v)
        const numbered=title.match(/^(Видео\s+)([#№]\s*\d+)$/i)
        return <a key={v.id} ref={active?selection:undefined} href={canShare(v)?videoPath(v.id):undefined} role="link" tabIndex={0}
          className={'video-pill'+(active?' active':'')} aria-current={active?'true':undefined}
          onClick={e=>{ if(!e.metaKey&&!e.ctrlKey&&!e.shiftKey){e.preventDefault();select(v.id)} }}
          onKeyDown={e=>{if(e.key==='Enter'&&!canShare(v))select(v.id)}}>
          <div className="cover">
            <Play fill="currentColor"/>
            {v.previewUrl && <img src={apiUrl(v.previewUrl)} alt="" loading="lazy" onError={e=>e.currentTarget.hidden=true}/>}
            <CoverStamp active={active} duration={duration}/>
            {!!v.progressPercent && <b style={{width:Math.min(100,v.progressPercent)+'%'}}/>}
          </div>
          <div className="card-copy">
            <strong title={title}>{numbered ? <><span>{numbered[1]}</span>{numbered[2]}</> : title}</strong>
            <div className="card-stats">
              <span title={'Просмотры · '+v.views.toLocaleString('ru-RU')}>
                <Eye role="img" aria-label="Просмотры"/>{count(v.views)}
              </span>
              <span title={'Лайки · '+v.likes.toLocaleString('ru-RU')}>
                <Heart role="img" aria-label="Лайки" fill={v.likedByMe?'currentColor':'none'}/>{count(v.likes)}
              </span>
            </div>
          </div>
        </a>
      })}
      {!videos.length && <div className="queue-empty"><ListVideo/>Очередь пуста</div>}
      {children}
      <div ref={end} aria-hidden="true"/>
    </div>
  </aside>
}

interface DetailsProps {
  video:VideoDto; mode:FeedMode; admin:boolean; like:()=>void; save:()=>void; share:()=>void
  filter:(key:'category'|'tag',value:string)=>void; report:()=>void; hide:()=>void; remove:()=>void; edit:()=>void; destroy:()=>void
}
export function Details({video:v,mode,admin,like,save,share,filter,report,hide,remove,edit,destroy}:DetailsProps){
  const [expanded,setExpanded]=useState(false)
  const title=caption(v)
  const long=title.length>124
  const date=new Date(v.createdAt)
  return <section className="details">
    <h1>{long&&!expanded?title.slice(0,124)+'…':title}
      {long && <button className="expand-text" onClick={()=>setExpanded(!expanded)}>{expanded?'Свернуть':'Ещё'}</button>}</h1>
    <div className="detail-row">
      <div className="numbers" title={'Просмотры · '+v.views.toLocaleString('ru-RU')}><Eye role="img" aria-label="Просмотры"/>{count(v.views)}
        {Number.isFinite(date.getTime()) && <><i/>{date.toLocaleDateString('ru-RU',{year:'numeric',month:'short',day:'numeric'})}</>}
      </div>
      <div className="reactions">
        <AppleButton aria-label="Лайк" aria-pressed={!!v.likedByMe} onClick={like}><Heart fill={v.likedByMe?'currentColor':'none'}/>{count(v.likes)}</AppleButton>
        <AppleButton aria-label="В избранное" title="В избранное" aria-pressed={!!v.favoriteByMe} onClick={save}><Bookmark fill={v.favoriteByMe?'currentColor':'none'}/><span>{v.favoriteByMe?'В избранном':'В избранное'}</span></AppleButton>
        {canShare(v)&&<AppleButton aria-label="Поделиться" title="Поделиться" onClick={share}><Share2/><span>Поделиться</span></AppleButton>}
        <GlassMenu label="Другие действия" trigger={<Ellipsis/>}>
            <button onClick={hide}><ThumbsDown/>Не интересно</button>
            <button onClick={report}><Flag/>Пожаловаться</button>
            {(mode==='continue'||mode==='history')&&<button onClick={remove}><History/>Убрать из истории</button>}
            {v.sourceMessageUrl?.startsWith('https://t.me/')&&<a href={v.sourceMessageUrl} target="_blank" rel="noreferrer"><ArrowUpRight/>Источник</a>}
            {admin&&<><button onClick={edit}><Pencil/>Редактировать</button><button className="danger" onClick={destroy}><Trash2/>Удалить</button></>}
        </GlassMenu>
      </div>
    </div>
    <div className="tag-row">
      {v.category && <button onClick={()=>filter('category',v.category!)}>{v.category}<ChevronRight/></button>}
      {[...new Set(v.tags?.split(',').map(t=>t.trim()).filter(Boolean))].map(t=><button key={t} onClick={()=>filter('tag',t)}>#{t}</button>)}
      {v.completed && <span><Check/>Просмотрено</span>}
    </div>
  </section>
}
