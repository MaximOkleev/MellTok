import { useEffect, useRef, useState } from 'react'
import { apiClient } from '../api/client'
import type { AuthResponse } from '../api/auth-api'

type AvatarResponse = { avatar?: string | null }
function normalized(data: AvatarResponse): string | null {
  return typeof data.avatar === 'string' && data.avatar.length < 180000 &&
    /^data:image\/jpeg;base64,[A-Za-z0-9+/]+={0,2}$/.test(data.avatar) ? data.avatar : null
}

export function useAvatar(auth: AuthResponse | null) {
  const key = auth?.sessionKey
  const active = useRef(key)
  active.current = key
  const seq = useRef(0)
  const [state, setState] = useState<{key:string;avatar:string|null}>()
  useEffect(()=>{
    const generation = ++seq.current
    if (!key) {setState(undefined); return}
    const controller = new AbortController()
    apiClient.request<AvatarResponse>('GET','/api/auth/avatar',{sessionKey:key,signal:controller.signal})
      .then(data=>{
        if (active.current===key && seq.current===generation) setState({key,avatar:normalized(data)})
      }).catch(()=>{})
    return ()=>controller.abort()
  },[key])

  async function updateAvatar(file: File | null) {
    if (!key || active.current!==key) return
    const generation = ++seq.current
    const form = file ? new FormData() : undefined
    if (form && file) form.append('file',file)
    const response = await apiClient.request<AvatarResponse>(file?'POST':'DELETE','/api/auth/avatar',{sessionKey:key,body:form})
    if (seq.current===generation && active.current===key) setState({key,avatar:normalized(response)})
  }
  return {avatar: state?.key===key ? state?.avatar ?? null : null, updateAvatar}
}
