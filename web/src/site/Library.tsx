import { offlineAllowed } from '../api/access-mode'
import { useEffect, useRef, useState, type MouseEvent, type ReactNode, type RefObject } from 'react'
import { ArrowUpDown, ArrowUpRight, Bookmark, Check, ChevronRight, Clock3, Ellipsis, Eye, Flag, Heart, History, ListVideo,
  Download, Pencil, Play, Share2, ThumbsDown, Trash2 } from 'lucide-react'
import { apiUrl } from '../api/client'
import type { VideoDto } from '../api/video-api'
import { clock, count, searchMoment, videoPath, type FeedMode, type SearchMoment } from './navigation'
import { AppleButton } from '../ui/Appearance'
import { GlassMenu, GlassSwitch, useGlass } from '../ui/Glass'
import { canShare, caption } from './video'

export function CoverStamp({duration,active=false}:{duration?:number|null;active?:boolean}){
  const seconds=Math.floor(duration || 0)
  if(!active && seconds<=0) return null
  return <span className="cover-stamp">
    {active ? <span className="wave" aria-hidden="true"><i/><i/><i/><i/></span> : <Clock3 aria-hidden="true"/>}
    {seconds>0 && <time dateTime={'PT'+seconds+'S'}>{clock(seconds)}</time>}
  </span>
}

type SelectResult = (video:VideoDto, moment:SearchMoment|null) => void
function followResult(event: MouseEvent<HTMLAnchorElement>, select:SelectResult, video:VideoDto, moment:SearchMoment|null) {
  if(event.metaKey || event.ctrlKey || event.shiftKey || event.altKey || event.button !== 0) return
  event.preventDefault()
  select(video, moment)
}

type QueueProps = {
  organize?:()=>void
  videos:VideoDto[]; id?:number; durations:Record<number,number>; list:RefObject<HTMLDivElement|null>
  mode:FeedMode; shorts:boolean; auto:boolean; toggle:()=>void; select:SelectResult; scroll:()=>void; children:React.ReactNode
}

// Keep the full order for Back, selection and pagination, but release distant
// images, SVGs and event handlers. A measured spacer preserves the scroll
// position even when captions wrap or the mobile grid has two columns.
const batchSize = 10
function QueueBatch({list, current, children}: {
  list: QueueProps['list']; current: boolean; children: () => ReactNode
}) {
  const ref = useRef<HTMLDivElement>(null)
  const [height, setHeight] = useState(0)
  const [focused, setFocused] = useState(false)
  useEffect(() => {
    const node = ref.current
    if (!node) return
    const mobile = window.matchMedia('(max-width: 900px)')
    const phone = window.matchMedia('(max-width: 720px)')
    let observer: IntersectionObserver
    const observe = () => {
      observer?.disconnect()
      setHeight(0)
      observer = new IntersectionObserver(([entry]) => {
        setHeight(entry.isIntersecting ? 0 : entry.boundingClientRect.height)
      }, { root: mobile.matches ? null : list.current, rootMargin: '640px 0px' })
      observer.observe(node)
    }
    observe()
    mobile.addEventListener('change', observe)
    phone.addEventListener('change', observe)
    return () => {
      observer.disconnect()
      mobile.removeEventListener('change', observe)
      phone.removeEventListener('change', observe)
    }
  }, [list])
  const visible = current || focused || !height
  return <div ref={ref} className="queue-batch" style={visible ? undefined : {height}}
    onFocus={() => setFocused(true)} onBlur={() => setFocused(false)}>
    {visible && children()}
  </div>
}

export function Queue({videos,id,durations,list,mode,shorts,auto,toggle,select,scroll,children,organize}:QueueProps){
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
    <div className="section-head">
      {organize ? <button className="organize-button" onClick={organize}
        aria-label="Порядок и перенос видео" title="Порядок и перенос видео"><ArrowUpDown/>Порядок</button>
        : <h2>{mode==='search'?'Найдено':'Дальше'}</h2>}
      <GlassSwitch label="Автопереход" checked={auto} toggle={toggle}/></div>
    <div className="video-list" ref={list} onScroll={e=>{
      const el=e.currentTarget
      if(el.scrollTop>0 && el.scrollHeight-el.scrollTop-el.clientHeight<180)scroll()
    }}>
      {Array.from({length: Math.ceil(videos.length / batchSize)}, (_, batch) => {
        const group = videos.slice(batch * batchSize, (batch + 1) * batchSize)
        return <QueueBatch key={group[0].id} list={list} current={group.some(v => v.id === id)}>
          {() => group.map(v=>{
            const active=id===v.id
            const duration=v.durationSec || durations[v.id]
            const title=caption(v)
            const numbered=title.match(/^(Видео\s+)([#№]\s*\d+)$/i)
            const moment=mode==='search' && canShare(v) ? searchMoment(v,shorts) : null
            return <a key={v.id} ref={active?selection:undefined} href={moment?.href ?? (canShare(v)?videoPath(v.id):undefined)} role="link" tabIndex={0}
              className={'video-pill'+(active?' active':'')} aria-current={active?'true':undefined}
              onClick={e=>followResult(e,select,v,moment)}
              onKeyDown={e=>{if(e.key==='Enter'&&!canShare(v))select(v,null)}}>
              <div className="cover">
                <Play fill="currentColor"/>
                {v.previewUrl && <img src={apiUrl(v.previewUrl)} alt="" loading="lazy" onError={e=>e.currentTarget.hidden=true}/>}
                <CoverStamp active={active} duration={duration}/>
                {!!v.progressPercent && <b style={{width:Math.min(100,v.progressPercent)+'%'}}/>}
              </div>
              <div className="card-copy">
                <strong title={title}>{numbered ? <><span>{numbered[1]}</span>{numbered[2]}</> : title}</strong>
                {moment && <span className="match-time"><Play aria-hidden="true" fill="currentColor"/>С {clock(moment.time)} · {moment.source}</span>}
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
        </QueueBatch>
      })}
      {!videos.length && <div className="queue-empty"><ListVideo/>Очередь пуста</div>}
      {children}
      <div ref={end} aria-hidden="true"/>
    </div>
  </aside>
}

interface DetailsProps {
  watchLater:()=>void; savingLater:boolean
  collect:()=>void; video:VideoDto; mode:FeedMode; admin:boolean; like:()=>void; save:()=>void; share:()=>void
  select:SelectResult
  filter:(key:'category'|'tag',value:string)=>void; report:()=>void; hide:()=>void; remove:()=>void; edit:()=>void; destroy:()=>void
}
export function Details({collect,watchLater,savingLater,video:v,mode,select,admin,like,save,share,filter,report,hide,remove,edit,destroy}:DetailsProps){
  const [expanded,setExpanded]=useState(false)
  const title=caption(v)
  const long=title.length>124
  const date=new Date(v.createdAt)
  const moment=mode==='search' && canShare(v) ? searchMoment(v) : null
  return <section className="details">
    <h1>{long&&!expanded?title.slice(0,124)+'…':title}
      {long && <button className="expand-text" onClick={()=>setExpanded(!expanded)}>{expanded?'Свернуть':'Ещё'}</button>}</h1>
    {mode==='recommended' && v.recommendationReason &&
      <p className="recommendation-reason">{v.recommendationReason}</p>}
    {moment && <a className="match-time" href={moment.href} onClick={e=>followResult(e,select,v,moment)}>
      <Play aria-hidden="true" fill="currentColor"/>Смотреть с {clock(moment.time)} · {moment.source}
    </a>}
    <div className="detail-row">
      <div className="numbers" title={'Просмотры · '+v.views.toLocaleString('ru-RU')}><Eye role="img" aria-label="Просмотры"/>{count(v.views)}
        {Number.isFinite(date.getTime()) && <><i/>{date.toLocaleDateString('ru-RU',{year:'numeric',month:'short',day:'numeric'})}</>}
      </div>
      <div className="reactions">
        <AppleButton aria-label="Лайк" aria-pressed={!!v.likedByMe} onClick={like}><Heart fill={v.likedByMe?'currentColor':'none'}/>{count(v.likes)}</AppleButton>
        <AppleButton aria-label="В избранное" title="В избранное" aria-pressed={!!v.favoriteByMe} onClick={save}><Bookmark fill={v.favoriteByMe?'currentColor':'none'}/><span>{v.favoriteByMe?'В избранном':'В избранное'}</span></AppleButton>
        <AppleButton aria-label="Посмотреть позже" title="Посмотреть позже" disabled={savingLater} onClick={watchLater}><Clock3/><span>Позже</span></AppleButton>
        <AppleButton aria-label="В коллекцию" title="В коллекцию" onClick={collect}><ListVideo/></AppleButton>
        {canShare(v)&&<AppleButton aria-label="Поделиться" title="Поделиться" onClick={share}><Share2/><span>Поделиться</span></AppleButton>}
        <GlassMenu label="Другие действия" trigger={<Ellipsis/>}>
            {offlineAllowed() && canShare(v)&&<a href={'/offline.html?save='+v.id}><Download/>Сохранить без сети</a>}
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
