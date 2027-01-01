import { offlineAllowed } from '../api/access-mode'
import { useEffect, useRef, useState, type ReactNode } from 'react'
import { ListVideo, Download, Bookmark, Car, ChevronDown, ChevronUp, CircleUserRound, Clapperboard, Clock3, CookingPot,
  FileText, Flame, Gamepad2, History, Home, Info, Keyboard, LayoutGrid, LogOut, MapPin, Menu, MonitorPlay, Music2, Palette, PawPrint,
  Search, Settings, Shield, SlidersHorizontal, Smile, Sofa, Sparkles, Trophy, Users, X } from 'lucide-react'
import { emptyFilters, searchPath, titles, type FeedMode, type Filters } from './navigation'
import { AppleButton } from '../ui/Appearance'
import { GlassMenu, useGlass } from '../ui/Glass'
import { quickCategories } from '../studio/categories'

const sections = [
  ['feed', Home], ['popular', Flame], ['latest', Sparkles],
  ['continue', Clock3], ['history', History], ['favorites', Bookmark]
] as const
const topicIcons = {
  Мемы: Smile, Игры: Gamepad2, Животные: PawPrint, Музыка: Music2, Спорт: Trophy,
  Места: MapPin, Транспорт: Car, Еда: CookingPot, Люди: Users, Быт: Sofa, Другое: LayoutGrid
}
const topics = quickCategories.map(name => [name, topicIcons[name]] as const)
type ShellProps = {
  auth: {username:string; role:string} | null
  avatar: string | null
  mode: FeedMode
  filters: Filters
  setFilters: (next: Filters) => void
  shorts: boolean
  canSwitch: boolean
  navigate: (path:string) => void
  toggleShorts: () => void
  login: () => void
  logout: () => void
  shortcuts: () => void
  install: () => void
  appearance: () => void
  about: () => void
  children: ReactNode
}

export function Shell({ auth,avatar,mode,filters,setFilters,shorts,canSwitch,navigate,toggleShorts,login,logout,shortcuts,appearance,about,install,children }:ShellProps) {
  const [drawer,setDrawer] = useState(false)
  const [expanded,setExpanded] = useState(false)
  const [filtersOpen,setFiltersOpen] = useState(false)
  const [suggesting,setSuggesting] = useState(false)
  const [highlight,setHighlight] = useState(-1)
  const tabs=useGlass('tabs')
  const sidebar=useGlass('sidebar')
  const selection=useGlass('selection')
  const search=useGlass('search')
  const popup=useGlass('popup')
  const [draft,setDraft] = useState(filters)
  const input = useRef<HTMLInputElement>(null)
  const query = filters.q.trim().toLowerCase()
  const suggestions = suggesting && !filtersOpen && query && !filters.category
    ? topics.filter(([name])=>name.toLowerCase().includes(query)).slice(0,4) : []
  const activeFilters = Boolean(filters.strict || filters.tag || filters.category || filters.sort !== 'relevance')
  useEffect(() => {
    function close(e:PointerEvent) {
      if (!(e.target as Element).closest('.site-search')) setFiltersOpen(false)
    }
    function keys(e:KeyboardEvent) {
      // The first Escape belongs to the open select. Keep the filter draft.
      if (e.target instanceof HTMLOptionElement) return
      if (e.key === 'Escape') { setDrawer(false); setFiltersOpen(false); input.current?.blur() }
      if (e.key === '/' && !e.ctrlKey && !e.metaKey && !document.querySelector('dialog[open],.modal-backdrop') &&
          !(e.target as Element).closest('input,textarea,select,[contenteditable]')) {
        e.preventDefault()
        input.current?.focus()
      }
    }
    document.addEventListener('pointerdown',close)
    document.addEventListener('keydown',keys)
    return () => { document.removeEventListener('pointerdown',close); document.removeEventListener('keydown',keys) }
  },[])
  const go = (path:string) => { setFiltersOpen(false); setSuggesting(false); setDrawer(false); navigate(path) }
  function chooseTopic(category:string) {
    go(searchPath({...filters,q:'',category}))
    input.current?.blur()
  }
  const nav = (entries: readonly typeof sections[number][]) => entries.map(([item,Icon]) => {
    const path = item === 'feed' ? '/' : '/' + item
    const active = item === mode || (item === 'feed' && mode === 'recommended')
    return <a key={item} href={path} ref={active?selection:undefined} aria-current={active ? 'page' : undefined} title={titles[item]}
      onClick={e=>{ if (!e.metaKey && !e.ctrlKey && !e.shiftKey) {e.preventDefault(); go(path)} }}>
      <Icon/><span>{titles[item]}</span></a>
  })
  return <>
    <header className="topbar">
      <div className="logo-area">
        <button className="icon-btn menu-trigger" onClick={()=>setDrawer(!drawer)} aria-expanded={drawer} aria-label="Меню">{drawer?<X/>:<Menu/>}</button>
        <a className="wordmark" href="/" onClick={e=>{e.preventDefault(); go('/')}}><img src="/mell-192.png" alt=""/>MellTok</a>
      </div>
      <div className="site-search popup-host">
        <form ref={search} className="search-box" role="search" onSubmit={e=>{e.preventDefault();go(searchPath(filters));input.current?.blur()}}>
          <button aria-label="Найти"><Search/></button>
          <input ref={input} value={filters.q} aria-label="Поиск видео" placeholder="Поиск видео"
            role="combobox" aria-autocomplete="list" aria-expanded={suggestions.length>0}
            aria-controls={suggestions.length?'topic-options':undefined}
            aria-activedescendant={suggestions[highlight]?'topic-'+highlight:undefined}
            onFocus={()=>{setFiltersOpen(false);setSuggesting(true);setHighlight(-1)}}
            onBlur={()=>setSuggesting(false)}
            onKeyDown={e=>{
              if (!suggestions.length || e.nativeEvent.isComposing) return
              if (e.key==='ArrowDown' || e.key==='ArrowUp') {
                e.preventDefault()
                const n=suggestions.length
                setHighlight(e.key==='ArrowDown' ? (highlight+1)%n : (highlight<=0?n-1:highlight-1))
              } else if (e.key==='Enter' && suggestions[highlight]) {
                e.preventDefault()
                chooseTopic(suggestions[highlight][0])
              }
            }}
            onChange={e=>{setHighlight(-1);setSuggesting(true);setFilters({...filters,q:e.target.value})}}/>
          {filters.q || activeFilters ? <button type="button" aria-label="Сбросить поиск" onClick={()=>go('/')}><X/></button> : <kbd>/</kbd>}
          <button type="button" className={activeFilters ? 'accent' : ''} title="Фильтры" aria-label="Фильтры" aria-expanded={filtersOpen}
            onClick={()=>{setDraft(filters); setFiltersOpen(!filtersOpen)}}><SlidersHorizontal/></button>
        </form>
        {suggestions.length>0 && <div ref={popup} className="pop topic-options" role="listbox" id="topic-options" aria-label="Темы">
          {suggestions.map(([name,Icon],index)=>
            <button type="button" key={name} id={'topic-'+index} role="option" aria-selected={highlight===index}
              tabIndex={-1} onMouseDown={e=>e.preventDefault()} onClick={()=>chooseTopic(name)}>
              <Icon/>{name}
            </button>)}
        </div>}
        {filtersOpen && <form ref={popup} className="pop filters" onSubmit={e=>{e.preventDefault();go(searchPath({...draft,q:filters.q}))}}>
          <h3>Фильтры</h3>
          <label style={{display:'flex',alignItems:'center',gap:8}}>
            <input type="checkbox" style={{width:18,height:18,flexShrink:0}} checked={!!draft.strict}
              onChange={e=>setDraft({...draft,strict:e.target.checked})}/>
            Строже отбирать совпадения по кадрам
          </label>
          <label>Категория<select value={draft.category} onChange={e=>setDraft({...draft,category:e.target.value})}>
            <option value="">Все категории</option>{topics.map(([name])=><option key={name}>{name}</option>)}</select></label>
          <label>Тег<input value={draft.tag} placeholder="Название тега" onChange={e=>setDraft({...draft,tag:e.target.value.replace(/^#/,'')})}/></label>
          <label>Сортировка<select value={draft.sort} onChange={e=>setDraft({...draft,sort:e.target.value})}>
            <option value="relevance">По релевантности</option><option value="latest">Сначала новые</option><option value="oldest">Сначала старые</option>
            <option value="views">По просмотрам</option><option value="likes">По лайкам</option><option value="rating">По рейтингу</option></select></label>
          <div className="pair"><button type="button" className="soft" onClick={()=>go(searchPath({...emptyFilters,q:filters.q}))}>Сбросить</button>
            <AppleButton className="hot">Применить</AppleButton></div>
        </form>}
      </div>
      <div className="top-actions">
        <div ref={tabs} className="mode-toggle">
          <button aria-pressed={!shorts} onClick={()=>shorts && toggleShorts()} title="Лента" aria-label="Лента"><MonitorPlay/><span>Лента</span></button>
          <button aria-pressed={shorts} disabled={!shorts && !canSwitch} onClick={()=>!shorts && toggleShorts()} title="Shorts" aria-label="Shorts"><Clapperboard/><span>Shorts</span></button>
        </div>
        {!auth ? <AppleButton className="hot login-trigger" onClick={login}><CircleUserRound/>Войти</AppleButton> :
          <GlassMenu profile label="Меню профиля" trigger={<><b>{avatar ? <img className="account-avatar" src={avatar} alt=""/> : Array.from(auth.username)[0]?.toUpperCase()}</b><span>{auth.username}</span><ChevronDown/></>}>
            <strong>{auth.username}</strong>
            <button onClick={()=>go('/interests')}><SlidersHorizontal/>Мои интересы</button>
            <button onClick={()=>go('/settings')}><Settings/>Настройки</button>
            <button onClick={()=>{setDrawer(false);about()}}><Info/>О MellTok</button>
            {auth.role==='ADMIN' && <button onClick={()=>go('/admin')}><Shield/>Контент-центр</button>}
            <button onClick={logout}><LogOut/>Выйти</button>
          </GlassMenu>}
      </div>
    </header>
    <div className={'site-body'+(drawer?' drawer-open':'')}>
      {drawer && <button className="drawer-shade" aria-label="Закрыть меню" onClick={()=>setDrawer(false)}/>}
      <aside className="sidebar" ref={sidebar}>
       <div className="sidebar-scroll">
        <nav className="feed-nav" aria-label="Разделы">
          {nav(sections.slice(0,3))}
          <h3>Библиотека</h3>
          {nav(sections.slice(3))}
          <button title="Коллекции" aria-current={mode==='collection'?'page':undefined} onClick={()=>go('/collections')}><ListVideo/><span>Коллекции</span></button>
          <button title="Мои интересы" onClick={()=>go('/interests')}><SlidersHorizontal/><span>Мои интересы</span></button>
          <h3>Темы</h3>
          {topics.slice(0,expanded?undefined:5).map(([name,Icon],index)=>
            <button key={name} title={name} className={'topic tone-'+index} aria-current={filters.category===name?'page':undefined}
              ref={filters.category===name?selection:undefined}
              onClick={()=>go(searchPath({...emptyFilters,category:name}))}><Icon/><span>{name}</span></button>)}
          <button className="more-topics" onClick={()=>setExpanded(!expanded)} aria-expanded={expanded}>
            {expanded?<ChevronUp/>:<ChevronDown/>}<span>{expanded?'Свернуть':'Все темы'}</span></button>
        </nav>
        <div className="sidebar-end">
          {offlineAllowed() && <button title="Без сети" onClick={()=>location.assign('/offline.html')}><MonitorPlay/><span>Без сети</span></button>}
          <button title="Установить MellTok" className="install-link" onClick={()=>{setDrawer(false);install()}}><Download/><span>Установить MellTok</span></button>
          <button title="Оформление" aria-label="Оформление" onClick={()=>{setDrawer(false);appearance()}}><Palette/><span>Оформление</span></button>
          <button title="Горячие клавиши" onClick={()=>{setDrawer(false);shortcuts()}}><Keyboard/><span>Горячие клавиши</span></button>
          <button title="О MellTok" onClick={()=>{setDrawer(false);about()}}><Info/><span>О MellTok</span></button>
          <a title="Лицензии" aria-label="Лицензии" href="/licenses/notices.html" target="_blank" rel="noopener noreferrer"><FileText/><span>Лицензии</span></a>
        </div>
       </div>
      </aside>
      {children}
    </div>
  </>
}
