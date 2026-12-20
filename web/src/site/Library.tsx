import { useEffect, useRef, useState, type RefObject } from 'react'
import { ArrowUpRight, Bookmark, Check, ChevronRight, Copy, Ellipsis, Eye, Flag, Heart, History, ListVideo,
  Pencil, Play, Share2, ThumbsDown, Trash2, X } from 'lucide-react'
import { apiUrl } from '../api/client'
import type { VideoDto } from '../api/video-api'
import { clock, count, videoPath, type FeedMode } from './navigation'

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
    {seconds>0 && <label className="check"><input type="checkbox" checked={timed} onChange={e=>{setTimed(e.target.checked);setResult('')}}/>
      Начать с {clock(seconds)}</label>}
    <button className="hot" onClick={()=>void copy()}><Copy/>Скопировать ссылку</button>
    {result && <p role="status">{result}</p>}
  </Dialog>
}

export function canShare(video:VideoDto) {
  return video.status==='ACTIVE' && video.processingStatus==='READY' && video.url.startsWith('/api/videos/')
}

export function caption(v:VideoDto){
  return v.caption?.trim() || 'Видео №' + (v.telegramMessageId ?? v.id)
}

type QueueProps = {
  videos:VideoDto[]; id?:number; durations:Record<number,number>; list:RefObject<HTMLDivElement|null>
  auto:boolean; toggle:()=>void; select:(id:number)=>void; scroll:()=>void; children:React.ReactNode
}
export function Queue({videos,id,durations,list,auto,toggle,select,scroll,children}:QueueProps){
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
      <button className="auto-toggle" role="switch" aria-checked={auto} onClick={toggle}>Автопереход<i/></button></div>
    <div className="video-list" ref={list} onScroll={e=>{
      const el=e.currentTarget
      if(el.scrollTop>0 && el.scrollHeight-el.scrollTop-el.clientHeight<180)scroll()
    }}>
      {videos.map(v=>{
        const active=id===v.id
        const duration=v.durationSec || durations[v.id]
        return <a key={v.id} href={canShare(v)?videoPath(v.id):undefined} role="link" tabIndex={0}
          className={'video-pill'+(active?' active':'')} aria-current={active?'true':undefined}
          onClick={e=>{ if(!e.metaKey&&!e.ctrlKey&&!e.shiftKey){e.preventDefault();select(v.id)} }}
          onKeyDown={e=>{if(e.key==='Enter'&&!canShare(v))select(v.id)}}>
          <div className="cover">
            <Play fill="currentColor"/>
            {v.previewUrl && <img src={apiUrl(v.previewUrl)} alt="" loading="lazy" onError={e=>e.currentTarget.hidden=true}/>}
            {active && <div className="wave"><i/><i/><i/><i/></div>}
            {duration>0 && <time>{clock(duration)}</time>}
            {!!v.progressPercent && <b style={{width:Math.min(100,v.progressPercent)+'%'}}/>}
          </div>
          <div className="card-copy"><strong>{caption(v)}</strong>
            <div className="card-stats"><Eye/>{count(v.views)}<Heart/>{count(v.likes)}</div>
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
  const [more,setMore]=useState(false)
  const [expanded,setExpanded]=useState(false)
  const menu=useRef<HTMLDivElement>(null)
  useEffect(()=>{
    const close=(e:PointerEvent)=>{if(!menu.current?.contains(e.target as Node)) setMore(false)}
    const esc=(e:KeyboardEvent)=>{if(e.key==='Escape')setMore(false)}
    document.addEventListener('pointerdown',close)
    document.addEventListener('keydown',esc)
    return ()=>{document.removeEventListener('pointerdown',close);document.removeEventListener('keydown',esc)}
  },[])
  const title=caption(v)
  const long=title.length>124
  const date=new Date(v.createdAt)
  return <section className="details">
    <h1>{long&&!expanded?title.slice(0,124)+'…':title}
      {long && <button className="expand-text" onClick={()=>setExpanded(!expanded)}>{expanded?'Свернуть':'Ещё'}</button>}</h1>
    <div className="detail-row">
      <div className="numbers"><Eye/>{count(v.views)}
        {Number.isFinite(date.getTime()) && <><i/>{date.toLocaleDateString('ru-RU',{year:'numeric',month:'short',day:'numeric'})}</>}
      </div>
      <div className="reactions">
        <button aria-label="Лайк" aria-pressed={!!v.likedByMe} onClick={like}><Heart fill={v.likedByMe?'currentColor':'none'}/>{count(v.likes)}</button>
        <button aria-label="В избранное" title="В избранное" aria-pressed={!!v.favoriteByMe} onClick={save}><Bookmark fill={v.favoriteByMe?'currentColor':'none'}/><span>{v.favoriteByMe?'В избранном':'В избранное'}</span></button>
        {canShare(v)&&<button aria-label="Поделиться" title="Поделиться" onClick={share}><Share2/><span>Поделиться</span></button>}
        <div ref={menu} className="popup-host">
          <button aria-label="Другие действия" aria-expanded={more} onClick={()=>setMore(!more)}><Ellipsis/></button>
          {more && <div className="pop detail-menu" onClick={()=>setMore(false)}>
            <button onClick={hide}><ThumbsDown/>Не интересно</button>
            <button onClick={report}><Flag/>Пожаловаться</button>
            {(mode==='continue'||mode==='history')&&<button onClick={remove}><History/>Убрать из истории</button>}
            {v.sourceMessageUrl?.startsWith('https://t.me/')&&<a href={v.sourceMessageUrl} target="_blank" rel="noreferrer"><ArrowUpRight/>Источник</a>}
            {admin&&<><button onClick={edit}><Pencil/>Редактировать</button><button className="danger" onClick={destroy}><Trash2/>Удалить</button></>}
          </div>}
        </div>
      </div>
    </div>
    <div className="tag-row">
      {v.category && <button onClick={()=>filter('category',v.category!)}>{v.category}<ChevronRight/></button>}
      {[...new Set(v.tags?.split(',').map(t=>t.trim()).filter(Boolean))].map(t=><button key={t} onClick={()=>filter('tag',t)}>#{t}</button>)}
      {v.completed && <span><Check/>Просмотрено</span>}
    </div>
  </section>
}
