import { createContext, useCallback, useContext, useEffect, useState, useSyncExternalStore,
  type ComponentProps, type ReactNode } from 'react'
import { Check, Droplets, Layers, Square } from 'lucide-react'
import { appearances, effectiveAppearance, readAppearance, saveAppearance, type Appearance } from './preferences'
import type { GlassFunction } from '../../vendor/liquid-glass.mjs'
import '../../vendor/apple-buttons.js'

const buttons = (window as Window & { AppleButtons?: {grow:number; lean:number} }).AppleButtons
if (buttons) Object.assign(buttons, {grow:3, lean:4})

const motion = matchMedia('(prefers-reduced-motion: reduce)')
const transparency = matchMedia('(prefers-reduced-transparency: reduce), (forced-colors: active)')
function usePreference(query: MediaQueryList) {
  return useSyncExternalStore(useCallback(notify=>{
    query.addEventListener('change',notify)
    return ()=>query.removeEventListener('change',notify)
  },[query]), ()=>query.matches)
}

type Theme = {
  choice: Appearance
  choose: (value: Appearance)=>void
  mode: Appearance
  animate: boolean
  glass: GlassFunction | null
}
const ThemeContext = createContext<Theme | null>(null)
export const useAppearance = () => useContext(ThemeContext)!

export function AppearanceProvider({children}:{children:ReactNode}) {
  const [choice,setChoice] = useState<Appearance>(readAppearance)
  const reduced = usePreference(motion)
  const mode = effectiveAppearance(choice,usePreference(transparency),reduced)
  const [engine,setEngine] = useState<GlassFunction | null>(null)
  const [failed,setFailed] = useState(false)
  useEffect(()=>{
    if (mode!=='glass' || engine || failed) return
    let active = true
    import('../../vendor/liquid-glass.mjs').then(({glass,config})=>{
      if (!active) return
      if (config.engine==='none' || !window.ResizeObserver || !window.Path2D ||
          !document.createElement('canvas').getContext('2d')) setFailed(true)
      else setEngine(()=>glass)
    }).catch(()=>{if(active) setFailed(true)})
    return ()=>{ active=false }
  },[mode,engine,failed])
  function choose(value: Appearance) {
    setChoice(value)
    saveAppearance(value)
  }
  const applied = failed && mode==='glass' ? 'light' : mode
  return <ThemeContext.Provider value={{choice,choose,mode:applied,animate:applied!=='classic' && !reduced,
    glass:applied==='glass' ? engine : null}}>
    <div className="web-site" data-appearance={applied}>{children}</div>
  </ThemeContext.Provider>
}

const icons = {glass:Droplets,light:Layers,classic:Square}
export function AppearancePicker({standalone=false}:{standalone?:boolean}) {
  const {choice,choose,mode} = useAppearance()
  return <fieldset className="appearance-picker" aria-label="Оформление интерфейса">
    {!standalone && <legend>Оформление интерфейса</legend>}
    {appearances.map(({id,label,hint})=>{
      const Icon=icons[id]
      return <label key={id} className="check appearance-option">
        <input type="radio" name="appearance" value={id} checked={choice===id} onChange={()=>choose(id)}/>
        <Icon/><span>{label}<small>{hint}</small></span>{choice===id && <Check/>}
      </label>
    })}
    {mode!==choice && <small role="status">С учётом настроек устройства и возможностей браузера включён режим «{appearances.find(a=>a.id===mode)?.label}».</small>}
  </fieldset>
}

export function AppleButton({className='',...props}:ComponentProps<'button'>) {
  const {animate}=useAppearance()
  return <button {...props} className={animate ? ('apple-button '+className).trim() : className}/>
}
