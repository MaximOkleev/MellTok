import { useEffect, useState } from 'react'
import { Check, ChevronRight, Clock3, ListVideo, Pencil, Play, Plus, Trash2 } from 'lucide-react'
import { filterCollections } from '../feed/collection'
import { personalApi, type Collection } from '../api/personal'
import { ApiError, getUserErrorMessage } from '../api/errors'
import { AppleButton } from '../ui/Appearance'
import { Dialog } from './Dialog'
import { interestTopics, normalizeInterests } from '../studio/categories'
import './personal.css'

type Props = {sessionKey:string; close:()=>void}

export function Collections({sessionKey,close,videoId,open,changed}:Props & {
  videoId?:number; open:(id:number,resume?:boolean)=>void; changed:(id:number, name?:string)=>void
}) {
  const api=personalApi(sessionKey)
  const [rows,setRows]=useState<Collection[]>([])
  const [query,setQuery]=useState('')
  const visible=filterCollections(rows,query)
  const [busy,setBusy]=useState(true)
  const [error,setError]=useState('')
  const [name,setName]=useState('')
  const [editing,setEditing]=useState<Collection>()
  const [removing,setRemoving]=useState<Collection>()
  const [notice,setNotice]=useState('')

  useEffect(()=>{
    let current=true
    personalApi(sessionKey).collections(videoId).then(data=>{
      if(current)setRows(data)
    }).catch(()=>{if(current)setError('Не удалось загрузить коллекции')})
      .finally(()=>{if(current)setBusy(false)})
    return ()=>{current=false}
  },[sessionKey,videoId])

  async function run(action:()=>Promise<void>){
    if(busy)return
    setBusy(true)
    setError('')
    setNotice('')
    try { await action() }
    catch(err){setError(err instanceof ApiError && err.status===409?'Такое название уже есть':getUserErrorMessage(err,'Не удалось сохранить изменения'))}
    finally {setBusy(false)}
  }
  function reset(){
    setName('')
    setEditing(undefined)
    setRemoving(undefined)
  }
  async function save(){
    const clean=name.trim()
    if(!clean)return
    if(editing){
      await api.rename(editing.id,clean)
      setRows(await api.collections(videoId))
      changed(editing.id,clean)
    }else{
      await api.create(clean,videoId)
      setRows(await api.collections(videoId))
      setNotice(videoId?'Видео добавлено в «'+clean+'»':'Коллекция создана')
    }
    setQuery('')
    reset()
  }
  function choose(row:Collection){
    if(!videoId){open(row.id);return}
    void run(async()=>{
      await api.include(row.id,videoId,!row.included)
      setRows(rows.map(r=>r.id===row.id?{...r,included:!r.included,count:r.count+(r.included?-1:1)}:r))
      setNotice(row.included?'Видео убрано из коллекции':'Видео добавлено в коллекцию')
      changed(row.id,row.name)
    })
  }
  return <Dialog title={videoId?'Сохранить в коллекцию':'Мои коллекции'} close={close}>
    {removing ? <>
      <p>Удалить коллекцию «{removing.name}»? Сами видео останутся в библиотеке.</p>
      <div className="pair"><button className="soft" onClick={reset} disabled={busy}>Отмена</button>
        <AppleButton className="hot" disabled={busy} onClick={()=>void run(async()=>{
          await api.remove(removing.id)
          setRows(rows.filter(r=>r.id!==removing.id))
          changed(removing.id)
          reset()
        })}>Удалить</AppleButton></div>
    </> : <>
      <form className="personal-form" onSubmit={e=>{e.preventDefault();void run(save)}}>
        <label>{editing?'Новое название':'Новая коллекция'}
          <input value={name} onChange={e=>setName(e.target.value)} maxLength={80}
            placeholder="Например, путешествия" disabled={busy}/></label>
        <div className="pair">
          {editing&&<button type="button" className="soft" onClick={reset}>Отмена</button>}
          <AppleButton type="submit" className="hot" disabled={busy||!name.trim()}>
            {editing?<Check/>:<Plus/>}{editing?'Сохранить':videoId?'Создать и добавить':'Создать'}
          </AppleButton>
        </div>
      </form>
      {!rows.length&&!busy&&!error&&<p>Здесь появятся ваши подборки. Добавляйте ролики из плеера или Shorts.</p>}
      {(rows.length>1||query)&&<div className="personal-form">
        <label>Поиск по коллекциям<input type="search" value={query} placeholder="Название"
          onChange={event=>setQuery(event.target.value)}/></label>
      </div>}
      {rows.length>0&&!visible.length&&<p>Совпадений нет. Измените запрос.</p>}
      <div className="personal-list">
        {visible.map(row=><div key={row.id}>
          <div className="personal-entry">
            <button className="personal-row" disabled={busy} onClick={()=>choose(row)}
              aria-pressed={videoId?row.included:undefined}>
              {videoId&&row.included?<Check/>:row.watchLater?<Clock3/>:<ListVideo/>}<span>{row.name}</span>
              <small>{row.count}</small>{!videoId&&<ChevronRight/>}
            </button>
            {!videoId&&row.resumeVideoId!=null&&<button className="personal-resume" disabled={busy}
              aria-label={'Продолжить просмотр «'+row.name+'»'} onClick={()=>open(row.id,true)}>
              <Play fill="currentColor"/>Продолжить
            </button>}
          </div>
          {!videoId&&!row.watchLater&&<>
            <button className="icon-btn" disabled={busy} aria-label={'Переименовать '+row.name}
              onClick={()=>{setEditing(row);setName(row.name);setNotice('')}}><Pencil/></button>
            <button className="icon-btn" disabled={busy} aria-label={'Удалить '+row.name}
              onClick={()=>{setRemoving(row);setNotice('')}}><Trash2/></button>
          </>}
        </div>)}
      </div>
    </>}
    {error?<p role="alert">{error}</p>:<p role="status">{busy?'Загрузка…':notice}</p>}
  </Dialog>
}

export function Interests({sessionKey,close,saved}:Props & {saved:()=>void}){
  const [values,setValues]=useState<string[]>([])
  const [learned,setLearned]=useState<string[]>([])
  useEffect(()=>{
    let active=true
    setLearned([])
    personalApi(sessionKey).learned().then(data=>{if(active)setLearned(data)}).catch(()=>{})
    return ()=>{active=false}
  },[sessionKey])
  const [ready,setReady]=useState(false)
  const [confirmReset,setConfirmReset]=useState(false)
  const [error,setError]=useState('')
  useEffect(()=>{
    personalApi(sessionKey).interests().then(data=>{
      setValues(normalizeInterests(data))
      setReady(true)
    }).catch(()=>setError('Не удалось загрузить интересы'))
  },[sessionKey])
  async function submit(reset=false){
    setReady(false)
    setError('')
    try {
      if(reset) await personalApi(sessionKey).resetLearned()
      else await personalApi(sessionKey).save(values)
      saved()
    } catch {
      setError(reset?'Не удалось сбросить рекомендации':'Не удалось сохранить интересы')
      setReady(true)
    }
  }
  if(confirmReset) return <Dialog title="Сбросить изученные интересы?" close={close}>
    <p>Лента начнёт учиться заново. История, лайки и сохранённые темы останутся. Скрытые ролики останутся скрытыми.</p>
    <p>Изменения тем, которые вы ещё не сохранили, пропадут. Отменить сброс нельзя.</p>
    {error&&<p role="alert">{error}</p>}
    <div className="pair"><button className="soft" disabled={!ready}
      onClick={()=>{setConfirmReset(false);setError('')}}>Отмена</button>
      <AppleButton className="hot" disabled={!ready} onClick={()=>void submit(true)}>Сбросить</AppleButton></div>
  </Dialog>
  return <Dialog title="Мои интересы" close={close}>
    <p>Выберите темы для ленты «Для тебя». Если снять все отметки, лента по-прежнему будет учитывать ваши просмотры и реакции.</p>
    <div className="interest-options">{interestTopics.map(label=>{
      const key=label.toLowerCase()
      const on=values.includes(key)
      return <button key={key} aria-pressed={on} disabled={!ready}
        onClick={()=>setValues(on?values.filter(v=>v!==key):[...values,key])}>
        {on&&<Check/>}{label}</button>
    })}</div>
    {error&&<p role="alert">{error}</p>}
    <div className="pair"><button className="soft" disabled={!ready||!values.length} onClick={()=>setValues([])}>Снять все</button>
      <AppleButton className="hot" disabled={!ready} onClick={()=>void submit()}>Сохранить</AppleButton></div>
    {learned.length>0&&<p>По просмотрам и реакциям вам могут быть интересны {learned.join(', ')}.</p>}
    <button className="reset-learned" disabled={!ready}
      onClick={()=>{setConfirmReset(true);setError('')}}>Сбросить изученные интересы…</button>
  </Dialog>
}
