import { apiClient, type ApiRequestOptions } from './client'
import type { VideoDto } from './video-api'

export type Collection = {id:number; name:string; count:number; included:boolean; watchLater:boolean; resumeVideoId:number|null}
type CollectionPage = Pick<Collection,'name'|'watchLater'|'resumeVideoId'> & {items:VideoDto[]; nextCursor:number|null}

export function collectionPage(id:number, options:ApiRequestOptions, before?:number, resume=false) {
  const query=before!=null?'?before='+before:resume?'?resume=true':''
  return apiClient.request<CollectionPage>('GET', '/api/me/collections/'+id+query,options)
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
    watchLater:(videoId:number)=>request<number>('PUT','collections/watch-later/videos/'+videoId),
    order:(id:number,videoId:number,direction:'up'|'down')=>
      request<void>('PUT','collections/'+id+'/videos/'+videoId+'/order',{direction}),
    move:(id:number,videoId:number,targetCollectionId:number)=>
      request<void>('POST','collections/'+id+'/videos/'+videoId+'/move',{targetCollectionId}),
    resume:(id:number,videoId:number)=>request<void>('PUT','collections/'+id+'/videos/'+videoId+'/resume'),
    resetLearned:()=>request<string[]>('POST','interests/reset-learned'),
    learned:()=>request<string[]>('GET','interests/learned'),
    interests:()=>request<string[]>('GET','interests'),
    save:(interests:string[])=>request<string[]>('PUT','interests',{interests})
  }
}
