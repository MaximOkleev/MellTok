import { useEffect, useRef, useState } from 'react'
import { getUserErrorMessage } from '../api/errors'

export function AvatarSettings({username,avatar,updateAvatar}: {
  username:string; avatar:string|null; updateAvatar:(file:File|null)=>Promise<void>
}) {
  const [file,setFile] = useState<File>()
  const [preview,setPreview] = useState('')
  const [busy,setBusy] = useState(false)
  const [message,setMessage] = useState('')
  const reader = useRef<FileReader | null>(null)
  useEffect(()=>()=>{reader.current?.abort()},[])
  function select(next?:File) {
    reader.current?.abort()
    setFile(undefined);setPreview('');setMessage('')
    if (!next) return
    if (!['image/jpeg','image/png'].includes(next.type) || next.size > 2*1024*1024 || !next.size) {
      setMessage('Выберите JPEG или PNG размером не более 2 МиБ.')
      return
    }
    const current = new FileReader()
    reader.current=current
    current.onload=()=>{
      if (reader.current!==current || typeof current.result!=='string') return
      setFile(next);setPreview(current.result)
    }
    current.onerror=()=>{if(reader.current===current)setMessage('Не удалось прочитать изображение.')}
    current.readAsDataURL(next)
  }
  async function save(next:File|null) {
    setBusy(true);setMessage('')
    try {
      await updateAvatar(next)
      setFile(undefined);setPreview('')
      setMessage(next?'Аватарка сохранена.':'Аватарка удалена.')
    } catch (error) {
      setMessage(getUserErrorMessage(error,'Не удалось сохранить аватарку.'))
    } finally {setBusy(false)}
  }
  return <section className="avatar-settings">
    <h3>Аватарка</h3>
    <div className="avatar-preview">{preview||avatar ? <img alt="Предпросмотр аватарки" src={preview||avatar||undefined}/> : <span>{Array.from(username)[0]?.toUpperCase()}</span>}</div>
    <label>JPEG или PNG, до 2 МиБ и 2048 × 2048<input type="file" accept="image/jpeg,image/png" disabled={busy} onChange={event=>{select(event.target.files?.[0]);event.target.value=''}}/></label>
    {file && <><p>Изображение будет обрезано до квадратной аватарки по центру.</p>
      <button type="button" className="hot" disabled={busy} onClick={()=>void save(file)}>Сохранить аватарку</button>
      <button type="button" className="subtle" disabled={busy} onClick={()=>select()}>Отмена</button></>}
    {avatar && !file && <button type="button" className="subtle" disabled={busy} onClick={()=>void save(null)}>Удалить аватарку</button>}
    {message && <p role="status">{message}</p>}
  </section>
}
