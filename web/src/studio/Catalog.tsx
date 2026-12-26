import { ChevronLeft, ChevronRight, Film, Play } from 'lucide-react'
import type { VideoDto } from '../api/video-api'
import { apiUrl } from '../api/client'
import { caption, canShare } from '../site/video'
import { CoverStamp } from '../site/Library'
import { AppleButton } from '../ui/Appearance'
import { videoAnalysisLabel } from './format'

export type CatalogPage = {page:number; total:number; size:number; issue:string; status:string}
const statuses:Record<string,string> = {
  ACTIVE:'Опубликовано', HIDDEN:'Скрыто', QUARANTINED:'Карантин', PROCESSING:'В обработке', FAILED:'Ошибка'
}
type Props = {
  videos:VideoDto[]
  page:CatalogPage|null
  busy:boolean
  switchPage:(page:number)=>void
  preview:(id:number)=>void
  edit:(id:number)=>void
}

export function StudioCatalog({videos,page,busy,switchPage,preview,edit}:Props){
  const pages=page?Math.ceil(page.total/page.size):1
  return <section className="studio-catalog" aria-label="Результаты фильтрации">
    <div className="catalog-head">
      <h2>Видео <span>{page?.total??videos.length}</span></h2>
      {page&&pages>1&&<div className="stepper">
        <span>{page.page+1} / {pages}</span>
        <button disabled={busy||page.page===0} onClick={()=>switchPage(page.page-1)} aria-label="Предыдущая страница"><ChevronLeft/></button>
        <button disabled={busy||page.page+1>=pages} onClick={()=>switchPage(page.page+1)} aria-label="Следующая страница"><ChevronRight/></button>
      </div>}
    </div>
    {!videos.length && <p>{busy?'Загружаем каталог…':'Нет подходящих видео.'}</p>}
    {videos.map(video=>{
      const state=video.status==='ACTIVE'&&video.processingStatus!=='READY'?video.processingStatus:video.status
      return <div key={video.id} className="catalog-item">
        <button className="catalog-preview" onClick={()=>preview(video.id)} aria-label={'Смотреть '+caption(video)}>
          <div className="cover"><Film/>{canShare(video)&&video.previewUrl&&
            <img loading="lazy" src={apiUrl(video.previewUrl)} alt="" onError={e=>e.currentTarget.hidden=true}/>}
            <CoverStamp duration={video.durationSec}/><Play/></div>
          <div>
            <strong>{caption(video)}</strong>
            <small>№ {video.id} · {video.category||'Без категории'}</small>
            {video.aiStatus && <small className={video.aiStatus==='FAILED'?'analysis-failed':''}>{videoAnalysisLabel(video)}</small>}
          </div>
        </button>
        <span className={'state '+state}>{statuses[state||'']||state}</span>
        <AppleButton className="soft" onClick={()=>edit(video.id)} disabled={busy}>Изменить</AppleButton>
      </div>
    })}
  </section>
}
