import { useEffect, useState } from 'react'
import { AppleButton } from '../ui/Appearance'
import { Dialog } from './Dialog'

interface InstallEvent extends Event {
  prompt:()=>Promise<void>
  userChoice:Promise<{outcome:'accepted'|'dismissed'}>
}
let pending:InstallEvent|null=null
function update(event:Event){
  if(event.type==='beforeinstallprompt') {
    event.preventDefault()
    pending=event as InstallEvent
  }else pending=null
  window.dispatchEvent(new Event('melltok:install'))
}
window.addEventListener('beforeinstallprompt',update)
window.addEventListener('appinstalled',update)

export function InstallDialog({close}:{close:()=>void}){
  const [available,setAvailable]=useState(!!pending)
  const [status,setStatus]=useState('')
  useEffect(()=>{
    const sync=()=>setAvailable(!!pending)
    window.addEventListener('melltok:install',sync)
    return ()=>window.removeEventListener('melltok:install',sync)
  },[])
  async function install(){
    const event=pending
    if(!event)return
    pending=null
    setAvailable(false)
    try{
      await event.prompt()
      if((await event.userChoice).outcome==='accepted')close()
    }catch{setStatus('Откройте меню браузера, чтобы завершить установку.')}
  }
  return <Dialog title="Установить MellTok" close={close}>
    {available&&<AppleButton className="hot" onClick={()=>void install()}>Установить на это устройство</AppleButton>}
    {['127.0.0.1','localhost','[::1]'].includes(location.hostname)
      ?<p>Этот адрес работает только на текущем устройстве. Для установки на телефон откройте на нём доступный HTTPS-адрес MellTok.</p>
      :!window.isSecureContext&&<p>Для установки откройте MellTok по HTTPS.</p>}
    <strong>Android</strong><p>В Chrome откройте меню ⋮ и выберите «Добавить на главный экран», затем «Установить».</p>
    <strong>iPhone</strong><p>В Safari нажмите «Поделиться», выберите «На экран Домой» и нажмите «Добавить».</p>
    <p>Чтобы смотреть нарезки со стримов Меллстроя без интернета, в меню ролика выберите «Сохранить без сети».</p>
    {status&&<p role="status">{status}</p>}
  </Dialog>
}
