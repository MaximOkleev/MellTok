import type { VideoDto } from '../api/video-api'

export function filterCollections<T extends {name:string}>(rows:T[], query:string) {
  const normalize=(text:string)=>text.toLowerCase().replace(/ё/g,'е')
  const words=normalize(query).split(/\s+/).filter(Boolean)
  return words.length?rows.filter(row=>words.every(word=>normalize(row.name).includes(word))):rows
}

// Keep the server's cursor. Only swap positions within pages we already have.
export function reorderVideos(videos:VideoDto[], id:number, direction:'up'|'down') {
  const index=videos.findIndex(video=>video.id===id)
  const other=index+(direction==='up'?-1:1)
  if(index<0 || !videos[other]) return videos
  const result=videos.slice()
  result[index]=videos[other]
  result[other]=videos[index]
  return result
}

export function afterMove(videos:VideoDto[], id:number) {
  const index=videos.findIndex(video=>video.id===id)
  if(index<0) return null
  return videos[index+1]?.id ?? videos[index-1]?.id ?? null
}

// Slow requests must not put an earlier video back at the top of "Continue".
export function collectionResumeWriter(save:(session:string, collectionId:number, videoId:number)=>Promise<void>) {
  let latest=''
  let pending=Promise.resolve()
  return (session:string,collectionId:number,videoId:number)=>{
    const key=session+'/'+collectionId+'/'+videoId
    if(key===latest) return pending
    latest=key
    pending=pending.then(()=>save(session,collectionId,videoId)).catch(()=>{
      if(latest===key) latest=''
    })
    return pending
  }
}
