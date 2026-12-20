import { useCallback, useEffect, useRef, useState, type ReactNode } from 'react'
import type { GlassFunction } from '../../vendor/liquid-glass.mjs'
import { Play } from 'lucide-react'
import { useAppearance } from './Appearance'

const pane = {tone:'dark', bezel:9, depth:12, gap:3, shine:0.44, glow:0.09, light:325, side:0.24} as const
const controllers = {
  sidebar: (glass:GlassFunction, el:HTMLElement) => glass(el,{...pane,bezel:16,depth:20,blur:12,shine:0.31}),
  selection: (glass:GlassFunction, el:HTMLElement) => glass(el,{...pane,bezel:8,depth:9,blur:6,shine:0.38}),
  play: (glass:GlassFunction, el:HTMLElement) => glass(el,{type:'clear',tone:'dark',blur:1.6,
    bright:1.06,shine:0.85,glow:0.14,rim:1.3,side:0.45,zoom:1.06,
    source:el.closest('.screen,.shorts-stage')?.querySelector('video.preview-video,.shorts-item.active video')}),
  search: (glass:GlassFunction, el:HTMLElement) => glass(el,{...pane,blur:7}),
  popup: (glass:GlassFunction, el:HTMLElement) => glass(el,{...pane,blur:15}),
  menu: (glass:GlassFunction, el:HTMLElement) => glass(el,{...pane,type:'menu',blur:16}),
  tabs: (glass:GlassFunction, el:HTMLElement) => glass(el,{...pane,type:'tabs',blur:5,
    drop:{grow:0.09,stretch:0.65,speed:20,glint:0.45}}),
  deck: (glass:GlassFunction, el:HTMLElement) => glass(el,{...pane,bezel:14,depth:18,blur:3,saturate:1.35,
    source:el.closest('.screen')?.querySelector('video')}),
  shorts: (glass:GlassFunction, el:HTMLElement) => glass(el,{...pane,blur:4,
    source:el.closest('.shorts-stage')?.querySelector('.shorts-item.active video')}),
  switch: (glass:GlassFunction, el:HTMLElement) => glass(el,{type:'switch',drop:{grow:0.23}}),
  slider: (glass:GlassFunction, el:HTMLElement) => glass(el,{type:'slider',drop:{grow:0.2}}),
  scrubber: (glass:GlassFunction, el:HTMLElement) => glass(el,{type:'scrubber',bar:5})
}

export function PlayLens({resume,shorts=false}:{resume:()=>void;shorts?:boolean}) {
  const {mode}=useAppearance()
  const lens=useGlass('play')
  if (shorts && mode==='classic') return null
  return <button type="button" className="center-play" ref={lens} onClick={resume} aria-label="Воспроизвести видео">
    <Play fill="currentColor"/>
  </button>
}

// Downsample the poster once per selection. No video frame loop or full-window blur.
export function AmbientLight({poster}:{poster?:string}) {
  const {mode}=useAppearance()
  const canvas=useRef<HTMLCanvasElement>(null)
  useEffect(()=>{
    const surface=canvas.current
    if (!surface || !poster || mode!=='glass') return
    const context=surface.getContext('2d')
    if (!context) return
    const image=new Image()
    image.decoding='async'
    image.onload=()=>{
      context.imageSmoothingQuality='high'
      context.drawImage(image,0,0,surface.width,surface.height)
      surface.classList.add('lit')
    }
    image.src=poster
    return ()=>{
      image.onload=null
      surface.classList.remove('lit')
    }
  },[mode,poster])
  return mode==='glass' && poster ? <canvas ref={canvas} className="ambient-light" width="3" height="2" aria-hidden="true"/> : null
}

// React 19 cleans up callback refs on unmount and when the mode or source changes.
export function useGlass(kind:keyof typeof controllers, sourceId?:number) {
  const {glass}=useAppearance()
  return useCallback((el:HTMLElement|null)=>{
    if (!el || !glass) return
    const controller=controllers[kind](glass,el)
    return ()=>controller.destroy()
  },[glass,kind,sourceId])
}

export function GlassSwitch({label,checked,toggle}:{label:string;checked:boolean;toggle:()=>void}) {
  const ref=useGlass('switch')
  return <label className="check auto-toggle">{label}
    <span ref={ref} className="switch-track">
      <input type="checkbox" role="switch" checked={checked} onChange={toggle}/>
    </span>
  </label>
}

type MenuProps = {
  label:string
  trigger:ReactNode
  children:ReactNode
  profile?:boolean
}
export function GlassMenu({trigger,label,children,profile=false}:MenuProps) {
  const {glass}=useAppearance()
  const mount=useGlass('menu')
  const host=useRef<HTMLDivElement>(null)
  const [open,setOpen]=useState(false)
  useEffect(()=>{
    if (!open) return
    if (glass) { setOpen(false); return }
    const outside=(e:PointerEvent)=>{if(!host.current?.contains(e.target as Node)) setOpen(false)}
    const escape=(e:KeyboardEvent)=>{if(e.key==='Escape')setOpen(false)}
    document.addEventListener('pointerdown',outside)
    document.addEventListener('keydown',escape)
    return ()=>{
      document.removeEventListener('pointerdown',outside)
      document.removeEventListener('keydown',escape)
    }
  },[open,glass])
  // The animated menu owns aria-expanded, focus and visibility. Keep the
  // ordinary popup independent while the module loads and in lighter modes.
  return <div key={glass?'glass':'plain'} className={'popup-host '+(profile?'profile-host':'actions-host')}
    ref={glass ? mount : host}>
    <button className={profile?'profile':undefined} aria-label={label}
      aria-expanded={glass?undefined:open} onClick={glass?undefined:()=>setOpen(!open)}>{trigger}</button>
    {(glass || open) && <div className={'pop '+(profile?'account-menu':'detail-menu')}
      onClick={glass?undefined:()=>setOpen(false)}>{children}</div>}
  </div>
}
