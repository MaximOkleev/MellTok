import { apiClient, type ApiRequestOptions } from './client'
import type { VideoDto } from './video-api'

export type Collection = {id:number; name:string; count:number; included:boolean}
type CollectionPage = {name:string; items:VideoDto[]; nextCursor:number|null}

export function collectionPage(id:number, options:ApiRequestOptions, before?:number) {
  return apiClient.request<CollectionPage>('GET', '/api/me/collections/'+id+(before?'?before='+before:''),options)
}

export function personalApi(sessionKey:string) {
  const request = <T>(method:string, path:string, body?:unknown) =>
    apiClient.request<T>(method, '/api/me/'+path, {sessionKey,body})
  return {
    collections:(videoId?:number)=>request<Collection[]>('GET','collections'+(videoId?'?videoId='+videoId:'')),
    create:(name:string,videoId?:number)=>request<number>('POST','collections',{name,videoId}),
    rename:(id:number,name:string)=>request<number>('PUT','collections/'+id,{name}),
    remove:(id:number)=>request<void>('DELETE','collections/'+id),
    include:(id:number,videoId:number,on:boolean)=>
      request<void>(on?'PUT':'DELETE','collections/'+id+'/videos/'+videoId),
    interests:()=>request<string[]>('GET','interests'),
    save:(interests:string[])=>request<string[]>('PUT','interests',{interests})
  }
}
