import { useEffect, useState } from 'react'
import { Check, ChevronRight, ListVideo, Pencil, Plus, Trash2 } from 'lucide-react'
import { personalApi, type Collection } from '../api/personal'
import { ApiError, getUserErrorMessage } from '../api/errors'
import { AppleButton } from '../ui/Appearance'
import { Dialog } from './Dialog'
import { onboardingInterests } from './Onboarding'
import './personal.css'

type Props = {sessionKey:string; close:()=>void}

export function Collections({sessionKey,close,videoId,open,changed}:Props & {
  videoId?:number; open:(id:number)=>void; changed:(id:number, name?:string)=>void
}) {
  const api=personalApi(sessionKey)
  const [rows,setRows]=useState<Collection[]>([])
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
      setRows(rows.map(r=>r.id===editing.id?{...r,name:clean}:r))
      changed(editing.id,clean)
    }else{
      const id=await api.create(clean,videoId)
      setRows([{id,name:clean,count:videoId?1:0,included:!!videoId},...rows])
      setNotice(videoId?'Видео добавлено в «'+clean+'»':'Коллекция создана')
    }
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
            placeholder="Например, посмотреть позже" disabled={busy}/></label>
        <div className="pair">
          {editing&&<button type="button" className="soft" onClick={reset}>Отмена</button>}
          <AppleButton type="submit" className="hot" disabled={busy||!name.trim()}>
            {editing?<Check/>:<Plus/>}{editing?'Сохранить':videoId?'Создать и добавить':'Создать'}
          </AppleButton>
        </div>
      </form>
      {!rows.length&&!busy&&!error&&<p>Здесь появятся ваши подборки. Добавляйте ролики из плеера или Shorts.</p>}
      <div className="personal-list">
        {rows.map(row=><div key={row.id}>
          <button className="personal-row" disabled={busy} onClick={()=>choose(row)}
            aria-pressed={videoId?row.included:undefined}>
            {videoId&&row.included?<Check/>:<ListVideo/>}<span>{row.name}</span>
            <small>{row.count}</small>{!videoId&&<ChevronRight/>}
          </button>
          {!videoId&&<>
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
  const [choices,setChoices]=useState(onboardingInterests)
  const [ready,setReady]=useState(false)
  const [error,setError]=useState('')
  useEffect(()=>{
    personalApi(sessionKey).interests().then(data=>{
      setValues(data)
      setChoices([...onboardingInterests,...data.filter(v=>!onboardingInterests.some(t=>t.toLowerCase()===v))])
      setReady(true)
    }).catch(()=>setError('Не удалось загрузить интересы'))
  },[sessionKey])
  async function save(){
    setReady(false)
    try {await personalApi(sessionKey).save(values);saved()}
    catch {setError('Не удалось сохранить интересы');setReady(true)}
  }
  return <Dialog title="Мои интересы" close={close}>
    <p>Выберите темы, которые хотите чаще видеть в ленте «Для тебя». Можно снять все отметки. История просмотров сохранится.</p>
    <div className="interest-options">{choices.map(label=>{
      const key=label.toLowerCase()
      const on=values.includes(key)
      return <button key={key} aria-pressed={on} disabled={!ready||(!on&&values.length>=12)}
        onClick={()=>setValues(on?values.filter(v=>v!==key):[...values,key])}>
        {on&&<Check/>}{label}</button>
    })}</div>
    {error&&<p role="alert">{error}</p>}
    <div className="pair"><button className="soft" disabled={!ready||!values.length} onClick={()=>setValues([])}>Снять все</button>
      <AppleButton className="hot" disabled={!ready} onClick={()=>void save()}>Сохранить</AppleButton></div>
  </Dialog>
}
