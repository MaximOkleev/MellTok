import { useEffect, useRef, useState } from 'react'
import { Copy, Download, X } from 'lucide-react'
import { clock, videoPath } from '../site/navigation'
import { AppleButton } from '../ui/Appearance'
import { GlassSwitch } from '../ui/Glass'

export function Dialog({title,close,children}:{title:string;close:()=>void;children:React.ReactNode}){
  const dialog=useRef<HTMLDialogElement>(null)
  useEffect(()=>{
    const el=dialog.current!
    el.showModal()
    return ()=>el.close()
  },[])
  return <dialog className="site-dialog" ref={dialog} aria-label={title} onCancel={e=>{e.preventDefault();close()}}
    onClick={e=>{if(e.target===dialog.current) close()}}>
    <div><div className="dialog-head"><h2>{title}</h2><button className="icon-btn" onClick={close} aria-label="Закрыть"><X/></button></div>
      {children}</div>
  </dialog>
}

export function ShareDialog({id,seconds,close}:{id:number;seconds:number;close:()=>void}){
  const [timed,setTimed]=useState(false)
  const [result,setResult]=useState('')
  const field=useRef<HTMLInputElement>(null)
  const link=location.origin+videoPath(id,false,timed?seconds:0)
  async function copy(){
    try{await navigator.clipboard.writeText(link);setResult('Ссылка скопирована')}
    catch{field.current?.select();setResult('Скопируйте выделенную ссылку вручную')}
  }
  return <Dialog title="Поделиться" close={close}>
    <input aria-label="Ссылка на видео" value={link} ref={field} readOnly onFocus={e=>e.target.select()}/>
    {seconds>0 && <GlassSwitch label={'Начать с '+clock(seconds)} checked={timed}
      toggle={()=>{setTimed(!timed);setResult('')}}/>}
    <AppleButton className="hot" onClick={()=>void copy()}><Copy/>Скопировать ссылку</AppleButton>
    <AppleButton onClick={()=>location.assign('/offline.html?save='+id)}><Download/>Сохранить без сети</AppleButton>
    {result && <p role="status">{result}</p>}
  </Dialog>
}
