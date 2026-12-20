import { useEffect, useRef, useState, type ReactNode } from 'react'
import { Bookmark, Car, ChevronDown, ChevronUp, CircleUserRound, Clapperboard, Clock3, CookingPot,
  Flame, Gamepad2, History, Home, Keyboard, LayoutGrid, LogOut, MapPin, Menu, MonitorPlay, Music2, PawPrint,
  Search, Settings, Shield, SlidersHorizontal, Smile, Sofa, Sparkles, Trophy, Users, X } from 'lucide-react'
import { emptyFilters, searchPath, titles, type FeedMode, type Filters } from './navigation'

const sections = [
  ['feed', Home], ['popular', Flame], ['latest', Sparkles],
  ['continue', Clock3], ['history', History], ['favorites', Bookmark]
] as const
const topics = [
  ['Мемы', Smile], ['Игры', Gamepad2], ['Животные', PawPrint], ['Музыка', Music2], ['Спорт', Trophy],
  ['Места', MapPin], ['Транспорт', Car], ['Еда', CookingPot], ['Люди', Users], ['Быт', Sofa], ['Другое', LayoutGrid]
] as const
type ShellProps = {
  auth: {username:string; role:string} | null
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
  children: ReactNode
}

export function Shell({ auth,mode,filters,setFilters,shorts,canSwitch,navigate,toggleShorts,login,logout,shortcuts,children }:ShellProps) {
  const [drawer,setDrawer] = useState(false)
  const [expanded,setExpanded] = useState(false)
  const [menu,setMenu] = useState<'account'|'filters'|null>(null)
  const [draft,setDraft] = useState(filters)
  const input = useRef<HTMLInputElement>(null)
  const activeFilters = Boolean(filters.tag || filters.category || filters.sort !== 'relevance')
  useEffect(() => {
    function close(e:PointerEvent) {
      if (!(e.target as Element).closest('.popup-host')) setMenu(null)
    }
    function keys(e:KeyboardEvent) {
      if (e.key === 'Escape') { setDrawer(false); setMenu(null); input.current?.blur() }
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
  const go = (path:string) => { setMenu(null); setDrawer(false); navigate(path) }
  const nav = (entries: readonly typeof sections[number][]) => entries.map(([item,Icon]) => {
    const path = item === 'feed' ? '/' : '/' + item
    const active = item === mode || (item === 'feed' && mode === 'recommended')
    return <a key={item} href={path} aria-current={active ? 'page' : undefined} title={titles[item]}
      onClick={e=>{ if (!e.metaKey && !e.ctrlKey && !e.shiftKey) {e.preventDefault(); go(path)} }}>
      <Icon/><span>{titles[item]}</span></a>
  })
  return <>
    <header className="topbar">
      <div className="logo-area">
        <button className="icon-btn menu-trigger" onClick={()=>setDrawer(!drawer)} aria-expanded={drawer} aria-label="Меню">{drawer?<X/>:<Menu/>}</button>
        <a className="wordmark" href="/" onClick={e=>{e.preventDefault(); go('/')}}><img src="/mell.svg" alt=""/>MellTok</a>
      </div>
      <div className="site-search popup-host">
        <form className="search-box" role="search" onSubmit={e=>{e.preventDefault();go(searchPath(filters));input.current?.blur()}}>
          <button aria-label="Найти"><Search/></button>
          <input ref={input} value={filters.q} aria-label="Поиск видео" placeholder="Поиск видео, категорий и тегов"
            onChange={e=>setFilters({...filters,q:e.target.value})}/>
          {filters.q || activeFilters ? <button type="button" aria-label="Сбросить поиск" onClick={()=>go('/')}><X/></button> : <kbd>/</kbd>}
          <button type="button" className={activeFilters ? 'accent' : ''} title="Фильтры" aria-label="Фильтры" aria-expanded={menu==='filters'}
            onClick={()=>{setDraft(filters); setMenu(menu==='filters'?null:'filters')}}><SlidersHorizontal/></button>
        </form>
        {menu==='filters' && <form className="pop filters" onSubmit={e=>{e.preventDefault();go(searchPath({...draft,q:filters.q}))}}>
          <h3>Фильтры</h3>
          <label>Категория<select value={draft.category} onChange={e=>setDraft({...draft,category:e.target.value})}>
            <option value="">Все категории</option>{topics.map(([name])=><option key={name}>{name}</option>)}</select></label>
          <label>Тег<input value={draft.tag} placeholder="Название тега" onChange={e=>setDraft({...draft,tag:e.target.value.replace(/^#/,'')})}/></label>
          <label>Сортировка<select value={draft.sort} onChange={e=>setDraft({...draft,sort:e.target.value})}>
            <option value="relevance">Сначала новые</option><option value="oldest">Сначала старые</option>
            <option value="views">По просмотрам</option><option value="likes">По лайкам</option><option value="rating">По рейтингу</option></select></label>
          <div className="pair"><button type="button" className="soft" onClick={()=>go(searchPath({...emptyFilters,q:filters.q}))}>Сбросить</button>
            <button className="hot">Применить</button></div>
        </form>}
      </div>
      <div className="top-actions">
        <div className="mode-toggle">
          <button aria-pressed={!shorts} onClick={()=>shorts && toggleShorts()} title="Лента" aria-label="Лента"><MonitorPlay/><span>Лента</span></button>
          <button aria-pressed={shorts} disabled={!shorts && !canSwitch} onClick={()=>!shorts && toggleShorts()} title="Shorts" aria-label="Shorts"><Clapperboard/><span>Shorts</span></button>
        </div>
        {!auth ? <button className="hot login-trigger" onClick={login}><CircleUserRound/>Войти</button> :
          <div className="popup-host">
            <button className="profile" aria-label="Меню профиля" aria-expanded={menu==='account'} onClick={()=>setMenu(menu==='account'?null:'account')}>
              <b>{auth.username.slice(0,1).toUpperCase()}</b><span>{auth.username}</span><ChevronDown/></button>
            {menu==='account' && <div className="pop account-menu">
              <strong>{auth.username}</strong>
              <button onClick={()=>go('/settings')}><Settings/>Настройки</button>
              {auth.role==='ADMIN' && <button onClick={()=>go('/admin')}><Shield/>Контент-центр</button>}
              <button onClick={()=>{setMenu(null);logout()}}><LogOut/>Выйти</button>
            </div>}
          </div>}
      </div>
    </header>
    <div className={'site-body'+(drawer?' drawer-open':'')}>
      {drawer && <button className="drawer-shade" aria-label="Закрыть меню" onClick={()=>setDrawer(false)}/>}
      <aside className="sidebar">
        <nav className="feed-nav" aria-label="Разделы">
          {nav(sections.slice(0,3))}
          <h3>Библиотека</h3>
          {nav(sections.slice(3))}
          <h3>Темы</h3>
          {topics.slice(0,expanded?undefined:5).map(([name,Icon],index)=>
            <button key={name} title={name} className={'topic tone-'+index} aria-current={filters.category===name?'page':undefined}
              onClick={()=>go(searchPath({...emptyFilters,category:name}))}><Icon/><span>{name}</span></button>)}
          <button className="more-topics" onClick={()=>setExpanded(!expanded)} aria-expanded={expanded}>
            {expanded?<ChevronUp/>:<ChevronDown/>}<span>{expanded?'Свернуть':'Все темы'}</span></button>
        </nav>
        <div className="sidebar-end">
          {auth?.role==='ADMIN' && <button onClick={()=>go('/admin')} title="Управление"><Shield/><span>Управление</span></button>}
          <button title="Горячие клавиши" onClick={()=>{setDrawer(false);shortcuts()}}><Keyboard/><span>Горячие клавиши</span></button>
        </div>
      </aside>
      {children}
    </div>
  </>
}
