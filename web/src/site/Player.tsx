import { useEffect, useRef, useState, type ReactNode, type RefObject } from 'react'
import { Expand, LoaderCircle, Maximize, Minimize, Pause, PictureInPicture2, Play, RotateCcw, Shrink, SkipForward, Volume1, Volume2, VolumeX } from 'lucide-react'
import { playbackRates } from '../api/player-settings'
import { clock } from './navigation'

type Props = {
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
  onSpeed: (rate:number) => void
  onCinema: () => void
  onFullscreen: () => void
  onPiP: () => void
  children: ReactNode
}

export function Player({player,poster,sheet,columns=10,seconds,cinema,speed,error,hasNext,next,onSpeed,onCinema,onFullscreen,onPiP,children}:Props) {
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
  function wake(){
    setIdle(false)
    window.clearTimeout(timer.current)
    timer.current=window.setTimeout(()=>setIdle(true),2600)
  }
  useEffect(()=>{
    const v=player.current
    if(!v) return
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
  },[player])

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
  return <div className={'screen'+(playing && idle?' idle':'')} onPointerMove={wake} onFocus={wake} onTouchStart={wake}>
    {poster && <img className="ambience" src={poster} alt=""/>}
    {children}
    {error ? <div className="player-problem" role="alert">{error}
      <button className="soft" onClick={()=>{player.current?.load();toggle()}}><RotateCcw/>Повторить</button>
    </div> : <>
      {!playing && <button className="center-play" aria-label="Воспроизвести видео" onClick={toggle}><Play fill="currentColor"/></button>}
      {waiting && <LoaderCircle className="waiting"/>}
      <div className="deck">
        <div className="seek-line" onMouseLeave={()=>setHover(null)} onMouseMove={e=>{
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
          <button title={playing?'Пауза':'Играть'} aria-label={playing?'Пауза':'Играть'} onClick={toggle}>
            {playing?<Pause fill="currentColor"/>:<Play fill="currentColor"/>}
          </button>
          <button aria-label="Следующее видео" title="Следующее видео" disabled={!hasNext} onClick={next}><SkipForward fill="currentColor"/></button>
          <button aria-label={muted?'Включить звук':'Выключить звук'} title="Звук (M)" onClick={()=>{
            const v=player.current
            if(v){v.muted=!muted;if(!v.volume)v.volume=0.6}
          }}>{muted?<VolumeX/>:volume<0.5?<Volume1/>:<Volume2/>}</button>
          <input className="volume" aria-label="Громкость" type="range" min="0" max="1" step="0.01" value={volume}
            style={{'--value':volume*100+'%'} as React.CSSProperties}
            onChange={e=>{const v=player.current;if(v){v.volume=Number(e.target.value);v.muted=!v.volume}}}/>
          <time>{clock(time)} <span>/ {clock(duration)}</span></time>
          <label className="speed" title="Скорость воспроизведения">{speed}×
            <select aria-label="Скорость" value={speed} onChange={e=>onSpeed(Number(e.target.value))}>
              {playbackRates.map(rate=><option key={rate} value={rate}>{rate}×</option>)}
            </select>
          </label>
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
