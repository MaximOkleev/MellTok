import { useEffect, useRef, useState, type ReactNode, type RefObject } from 'react'
import { Check, Expand, Gauge, LoaderCircle, Maximize, Minimize, Pause, PictureInPicture2, Play, RotateCcw, Shrink, SkipForward, Volume1, Volume2, VolumeX } from 'lucide-react'
import { playbackRates } from '../api/player-settings'
import { clock } from '../site/navigation'
import { AppleButton } from '../ui/Appearance'
import { PlayLens, useGlass } from '../ui/Glass'
import { retryMedia } from './recovery'

type Props = {
  videoId: number
  player: RefObject<HTMLVideoElement | null>
  poster?: string
  sheet?: string
  columns?: number
  seconds?: number | null
  cinema: boolean
  speed: number
  error: string
  hasNext: boolean
  next: () => void
  onMute: () => void
  onSpeed: (rate:number) => void
  onCinema: () => void
  onFullscreen: () => void
  onPiP: () => void
  children: ReactNode
}

function SpeedControl({speed,onSpeed}:Pick<Props,'speed'|'onSpeed'>) {
  const [open,setOpen]=useState(false)
  const host=useRef<HTMLDivElement>(null)
  const trigger=useRef<HTMLButtonElement>(null)
  const popup=useGlass('popup')

  useEffect(()=>{
    if(!open) return
    host.current?.querySelector<HTMLButtonElement>('[aria-checked=true]')?.focus({preventScroll:true})
    const outside=(e:PointerEvent)=>{
      if(!host.current?.contains(e.target as Node)) setOpen(false)
    }
    document.addEventListener('pointerdown',outside)
    return ()=>document.removeEventListener('pointerdown',outside)
  },[open])

  function close(){
    setOpen(false)
    trigger.current?.focus({preventScroll:true})
  }
  return <div className="speed-control" ref={host} onBlur={e=>{
    if(e.relatedTarget && !e.currentTarget.contains(e.relatedTarget)) setOpen(false)
  }} onKeyDown={e=>{
    if(open && e.key==='Escape'){e.preventDefault();e.stopPropagation();close()}
    if(open && e.key==='Tab') close()
    if(!open && (e.key==='ArrowDown' || e.key==='ArrowUp')){e.preventDefault();setOpen(true)}
  }}>
    <button className="speed" type="button" ref={trigger} title="Скорость воспроизведения"
      aria-label={'Скорость воспроизведения, '+speed+'×'} aria-haspopup="menu" aria-expanded={open}
      onClick={()=>setOpen(!open)}>{speed}×</button>
    {open && <div className="speed-panel" ref={popup}>
      <div className="speed-heading"><Gauge aria-hidden="true"/>Скорость</div>
      <div className="speed-options" role="menu" aria-label="Скорость воспроизведения">
        {playbackRates.map((rate,i)=><button type="button" role="menuitemradio" key={rate}
          aria-checked={rate===speed} tabIndex={-1} onClick={()=>{onSpeed(rate);close()}}
          onKeyDown={e=>{
            const count=playbackRates.length
            const positions:Record<string,number>={ArrowLeft:i-1,ArrowRight:i+1,ArrowUp:i-3,ArrowDown:i+3,Home:0,End:count-1}
            if(typeof positions[e.key]!=='number') return
            e.preventDefault()
            const options=e.currentTarget.parentElement?.querySelectorAll('button')
            options?.[(positions[e.key]+count)%count].focus({preventScroll:true})
          }}>
          {rate===speed && <Check aria-hidden="true"/>}{rate}×
        </button>)}
      </div>
    </div>}
  </div>
}

export function Player({videoId,player,poster,sheet,columns=10,seconds,cinema,speed,error,hasNext,next,onMute,onSpeed,onCinema,onFullscreen,onPiP,children}:Props) {
  const [playing,setPlaying]=useState(false)
  const [waiting,setWaiting]=useState(false)
  const [time,setTime]=useState(0)
  const [duration,setDuration]=useState(seconds || 0)
  const [volume,setVolume]=useState(1)
  const [full,setFull]=useState(false)
  const [idle,setIdle]=useState(false)
  const [hover,setHover]=useState<number|null>(null)
  const timer = useRef<number | undefined>(undefined)
  const click = useRef<number | undefined>(undefined)
  const deck=useGlass('deck',videoId)
  const scrubber=useGlass('scrubber')
  const slider=useGlass('slider')
  function wake(){
    setIdle(false)
    window.clearTimeout(timer.current)
    timer.current=window.setTimeout(()=>setIdle(true),2600)
  }
  useEffect(()=>{
    const v=player.current
    if(!v) return
    setHover(null)
    setDuration(seconds || 0)
    const update=()=>{
      setPlaying(!v.paused && !v.ended)
      setTime(v.currentTime)
      setVolume(v.muted ? 0 : v.volume)
      setWaiting(!v.paused && v.readyState < 3)
      if(Number.isFinite(v.duration)) setDuration(v.duration)
    }
    const fullscreen=()=>setFull(Boolean(document.fullscreenElement))
    const events=['play','playing','pause','ended','waiting','volumechange','timeupdate','durationchange','canplay','seeked']
    events.forEach(name=>v.addEventListener(name,update))
    document.addEventListener('fullscreenchange',fullscreen)
    update()
    wake()
    const toggle=()=>v.paused ? void v.play().catch(()=>undefined) : v.pause()
    const handleClick=(e:MouseEvent)=>{
      window.clearTimeout(click.current)
      if(e.detail === 1) click.current=window.setTimeout(toggle,220)
    }
    v.addEventListener('click',handleClick)
    return ()=>{
      events.forEach(name=>v.removeEventListener(name,update))
      document.removeEventListener('fullscreenchange',fullscreen)
      window.clearTimeout(timer.current)
      window.clearTimeout(click.current)
      v.removeEventListener('click',handleClick)
    }
  },[player,videoId])

  function toggle() {
    const v=player.current
    if(!v) return
    if(v.paused) void v.play().catch(()=>undefined)
    else v.pause()
    wake()
  }
  const progress=duration>0 ? Math.min(time/duration,1) : 0
  const frames=Math.max(1,columns)
  const frame=Math.min(frames-1,Math.floor((hover || 0)*frames))
  const muted=volume===0
  const percent=Math.round(volume*100)+'%'
  return <div className={'screen'+(playing && idle?' idle':'')} onPointerMove={wake} onFocus={wake} onTouchStart={wake}>
    {poster && <img className="ambience" src={poster} alt=""/>}
    {children}
    {error ? <div className="player-problem" role="alert">{error}
      <button className="soft" onClick={()=>retryMedia(player.current)}><RotateCcw/>Повторить</button>
    </div> : <>
      {!playing && <PlayLens key={videoId} resume={toggle}/>}
      {waiting && <LoaderCircle className="waiting"/>}
      <div ref={deck} className="deck">
        <div ref={scrubber} className="seek-line" onMouseLeave={()=>setHover(null)} onMouseMove={e=>{
          const rect=e.currentTarget.getBoundingClientRect()
          setHover(Math.max(0,Math.min(1,(e.clientX-rect.left)/rect.width)))
        }}>
          {hover!==null && duration>0 && <div className="scrub-tip" style={{left:'clamp(72px,'+hover*100+'%,100% - 72px)'}}>
            {sheet && <div style={{backgroundImage:'url("'+sheet+'")',backgroundSize:frames*100+'% 100%',backgroundPosition:(frame/Math.max(1,frames-1))*100+'% 0'}}/>}
            {clock(hover*duration)}
          </div>}
          <input type="range" min="0" max={duration || 1} step="0.05" value={time} disabled={!duration}
            aria-label="Позиция видео" aria-valuetext={clock(time)} style={{'--value':progress*100+'%'} as React.CSSProperties}
            onChange={e=>{ if(player.current)player.current.currentTime=Number(e.target.value); setTime(Number(e.target.value)) }}/>
        </div>
        <div className="deck-row">
          <AppleButton title={playing?'Пауза':'Играть'} aria-label={playing?'Пауза':'Играть'} onClick={toggle}>
            {playing?<Pause fill="currentColor"/>:<Play fill="currentColor"/>}
          </AppleButton>
          <AppleButton aria-label="Следующее видео" title="Следующее видео" disabled={!hasNext} onClick={next}><SkipForward fill="currentColor"/></AppleButton>
          <button aria-label={muted?'Включить звук':'Выключить звук'} title="Звук (M)" onClick={onMute}>
            {muted?<VolumeX/>:volume<0.5?<Volume1/>:<Volume2/>}
          </button>
          <div className="volume-control">
            <div className="volume-track" ref={slider}>
              <input className="volume" aria-label="Громкость" aria-valuetext={percent} type="range" min="0" max="1" step="0.01" value={volume}
                style={{'--value':percent} as React.CSSProperties}
                onChange={e=>{
                  const v=player.current
                  if(!v) return
                  v.volume=e.currentTarget.valueAsNumber
                  v.muted=v.volume===0
                  setVolume(v.volume)
                }}/>
            </div>
            <span className="volume-value" aria-hidden="true">{percent}</span>
          </div>
          <time className={duration>=3600?'long-video':undefined}>{clock(time)} <span>/ {clock(duration)}</span></time>
          <SpeedControl speed={speed} onSpeed={onSpeed}/>
          {document.pictureInPictureEnabled && <button className="pip" title="Картинка в картинке" aria-label="Картинка в картинке" onClick={onPiP}><PictureInPicture2/></button>}
          {!full && <button className="cinema-toggle" title="Кинозал (T)" aria-label="Кинозал" aria-pressed={cinema} onClick={onCinema}>
            {cinema ? <Shrink/> : <Expand/>}</button>}
          <button title="На весь экран (F)" aria-label={full?'Выйти из полноэкранного режима':'На весь экран'} onClick={onFullscreen}>
            {full?<Minimize/>:<Maximize/>}</button>
        </div>
      </div>
    </>}
  </div>
}
