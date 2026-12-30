'use strict'
const get = id => document.getElementById(id)
const player = document.querySelector('video')
const statusText = get('status')
const id = Number(new URLSearchParams(location.search).get('save'))
const mb = bytes => (bytes / 1048576).toFixed(1) + ' МБ'
let db, playing, controller
let policyAllowed = false
const limit = 500 * 1048576
const publicFetch = (url, options) => fetch(url, {credentials:'omit', cache:'no-store', redirect:'error', ...options})
const keep = get('keep')
const compact = get('compact')
const format = 'video/webm;codecs=vp8,opus'
get('compact-option').hidden = !(player.captureStream && player.requestVideoFrameCallback &&
  window.MediaRecorder?.isTypeSupported(format) && HTMLCanvasElement.prototype.captureStream)
const temporaryNotice = get('notice').textContent
function mode() {
  get('notice').textContent = keep.checked
    ? 'Видео, незавершённые загрузки и позиции останутся доступны всем в этом браузере после выхода. Лимит 100 МБ на ролик и 500 МБ на библиотеку.'
    : temporaryNotice
  get('save').textContent = keep.checked ? 'Сохранить на устройстве' : 'Загрузить в эту вкладку'
}
keep.onchange = mode
get('pause').onclick = () => controller?.abort()
get('close').onclick = stop
function lock() {
  controller?.abort()
  stop()
}
window.addEventListener('storage', e => { if (e.key === 'melltok_offline_lock') lock() })
window.addEventListener('pagehide', lock)
get('clear').onclick = async () => {
  if (!confirm('Удалить все полные и частичные копии в этом браузере для всех пользователей?')) return
  lock()
  try {
    await transaction(['titles','files'], 'readwrite', store => {
      store('files').clear()
      return store('titles').clear()
    })
    location.reload()
  } catch { statusText.textContent = 'Не удалось очистить библиотеку' }
}

function openLibrary() {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open('melltok-public-downloads', 1)
    req.onupgradeneeded = () => {
      req.result.createObjectStore('titles')
      req.result.createObjectStore('files')
    }
    req.onerror = () => reject(req.error)
    req.onsuccess = () => resolve(req.result)
  })
}

// Store metadata and bytes atomically. Listing never loads video blobs.
function transaction(stores, mode, action) {
  return new Promise((resolve, reject) => {
    const tx = db.transaction(stores, mode)
    tx.onabort = () => reject(tx.error)
    const request = action(name => tx.objectStore(name))
    tx.oncomplete = () => resolve(request.result)
  })
}

function stop() {
  playing = null
  player.pause()
  if (player.src) URL.revokeObjectURL(player.src)
  player.removeAttribute('src')
  player.load()
  player.hidden = true
  get('close').hidden = get('sync').hidden = true
}

async function playFile(file, row) {
  if (!policyAllowed) return
  stop()
  player.src = URL.createObjectURL(file)
  playing = row
  if (row?.position) player.currentTime = row.position
  player.hidden = get('close').hidden = false
  get('sync').hidden = !row?.owner
  player.scrollIntoView({block:'nearest'})
  try { await player.play() } catch { statusText.textContent = 'Нажмите кнопку воспроизведения' }
}

player.ontimeupdate = () => {
  const row = playing
  const position = Math.floor(player.currentTime)
  if (!row || !position || row.position === position) return
  row.position = position
  row.positionAt = Date.now()
  const tx = db.transaction('titles', 'readwrite')
  const titles = tx.objectStore('titles')
  const req = titles.get(row.id)
  req.onsuccess = () => {
    if (req.result?.saved === row.saved) titles.put({...req.result, position, positionAt: row.positionAt}, row.id)
  }
  tx.onabort = () => { statusText.textContent = 'Не удалось сохранить позицию' }
}

async function account() {
  const res = await fetch('/api/auth/me', {cache:'no-store', redirect:'error'})
  if (res.status === 401) return null
  if (!res.ok) throw Error()
  return res.json()
}

get('sync').onclick = async () => {
  const row = playing
  if (!row?.owner || !row.position) return
  try {
    const user = await account()
    if (!user || user.id !== row.owner) {
      statusText.textContent = 'Войдите в аккаунт, из которого сохранён ролик'
      return
    }
    if (playing !== row || !confirm('Передать позицию ' + row.position + ' с в аккаунт ' + user.username + '? Если вы уже посмотрели дальше, позиция в аккаунте сохранится.')) return
    const response = await fetch('/api/videos/' + row.id + '/progress', {
      method:'POST', redirect:'error', headers:{'Content-Type':'application/json','X-MellTok-Request':'1','X-MellTok-User':String(user.id)},
      body:JSON.stringify({positionSec:row.position,offlineResume:true,historyGeneration:row.historyGeneration ?? 0,eventAtMs:row.positionAt ?? row.saved})
    })
    if (response.status === 409) { statusText.textContent = 'История изменилась. Откройте видео онлайн заново.'; return }
    if (!response.ok) throw Error()
    statusText.textContent = 'Позиция передана'
  } catch { statusText.textContent = 'Позиция осталась на устройстве. Повторите при подключении.' }
}

async function show() {
  if (!policyAllowed || !db) return false
  const rows = await transaction(['titles'], 'readonly', store => store('titles').getAll())
  get('clear').hidden = !rows.length
  get('info').textContent = rows.length ? 'Занято ' + mb(rows.reduce((n,r) => n + r.size, 0)) + ' из 500 МБ · Доступно всем в этом браузере'
    : 'Здесь появятся ролики, которые вы сохраните через меню «Поделиться».'
  get('list').replaceChildren()
  for (const row of rows.sort((a,b) => b.saved - a.saved)) {
    const article = document.createElement('article')
    const play = document.createElement('button')
    play.textContent = (row.partial ? 'Продолжить загрузку · ' : '▶  ') + row.title
    const size = document.createElement('small')
    size.textContent = mb(row.size) + (row.compressed ? ' · до 480p' : '')
    play.append(size)
    play.onclick = async () => {
      if (row.partial) {
        if (row.id !== id) location.assign('/offline.html?save=' + row.id)
        else { keep.checked = true; compact.checked = !!row.compact; mode(); get('save').click() }
        return
      }
      try {
        const file = await transaction(['files'], 'readonly', store => store('files').get(row.id))
        await playFile(file, row)
      } catch { statusText.textContent = 'Не удалось запустить видео. Попробуйте открыть его в плеере.' }
    }
    const remove = document.createElement('button')
    remove.textContent = 'Удалить'
    remove.onclick = async () => {
      if (!confirm('Удалить копию с этого устройства?')) return
      try {
        await transaction(['titles','files'], 'readwrite', store => {
          store('titles').delete(row.id)
          return store('files').delete(row.id)
        })
        if (playing?.id === row.id) stop()
        if (row.id === id) controller?.abort()
        statusText.textContent = 'Копия удалена'
        await show()
      } catch { statusText.textContent = 'Не удалось удалить копию' }
    }
    article.append(play, remove)
    get('list').append(article)
  }
  return rows.some(row => row.id === id && !row.partial)
}

function checkpoint(file, row, signal) {
  return new Promise((resolve,reject) => {
    const tx = db.transaction(['files','titles'], 'readwrite')
    const titles = tx.objectStore('titles')
    const req = titles.getAll()
    tx.oncomplete = resolve
    tx.onabort = () => reject(tx.error || Error('changed'))
    req.onsuccess = () => {
      const current = req.result.find(item => item.id === id)
      const used = req.result.reduce((n,r) => n + (r.id === id ? 0 : r.size), 0)
      if (signal.aborted || (current && (!current.partial || current.owner !== row.owner)) || used + row.total > limit) {
        if (used + row.total > limit) reject(new DOMException('Full','QuotaExceededError'))
        tx.abort()
        return
      }
      tx.objectStore('files').put(file, id)
      titles.put(row, id)
    }
  })
}

// Only the local blob is played. Never open a microphone or camera.
async function compress(file, signal) {
  const source = document.createElement('video')
  source.playsInline = source.muted = true
  const url = URL.createObjectURL(file)
  let stream, captured, recorder, timer, cancel, callback
  try {
    return await new Promise((resolve,reject)=>{
      const fail = () => reject(Error('compression'))
      cancel = fail
      signal.addEventListener('abort',cancel,{once:true})
      timer = setTimeout(fail, 15000)
      source.onerror = fail
      source.onloadeddata = () => {
        try {
          if (!Number.isFinite(source.duration) || source.duration <= 0 || source.duration > 300) return fail()
          clearTimeout(timer)
          timer = setTimeout(fail, source.duration * 1250 + 10000)
          const canvas = document.createElement('canvas')
          const scale = Math.min(1,480/Math.min(source.videoWidth,source.videoHeight),854/Math.max(source.videoWidth,source.videoHeight))
          canvas.width = 2*Math.max(1,Math.round(source.videoWidth*scale/2))
          canvas.height = 2*Math.max(1,Math.round(source.videoHeight*scale/2))
          const context = canvas.getContext('2d')
          const draw = () => {
            context.drawImage(source,0,0,canvas.width,canvas.height)
            get('meter').value = source.currentTime
            callback = source.requestVideoFrameCallback(draw)
          }
          get('meter').max = source.duration
          draw()
          captured = source.captureStream()
          stream = canvas.captureStream(24)
          for (const track of captured.getAudioTracks()) stream.addTrack(track)
          recorder = new MediaRecorder(stream,{mimeType:format,videoBitsPerSecond:650000,audioBitsPerSecond:96000})
          const chunks = []
          recorder.ondataavailable = event => chunks.push(event.data)
          recorder.onerror = fail
          recorder.onstop = () => {
            const copy = new Blob(chunks,{type:format})
            if (!source.ended || !copy.size) return fail()
            resolve(copy.size<file.size ? copy : file)
          }
          source.onended = () => {if(recorder.state!=='inactive')recorder.stop()}
          recorder.start(1000)
          source.play().catch(fail)
        } catch { fail() }
      }
      source.src = url
    })
  } finally {
    clearTimeout(timer)
    signal.removeEventListener('abort',cancel)
    if (callback) source.cancelVideoFrameCallback(callback)
    if (recorder && recorder.state!=='inactive') recorder.stop()
    for (const media of [stream,captured]) media?.getTracks().forEach(track=>track.stop())
    source.pause()
    source.removeAttribute('src')
    source.load()
    URL.revokeObjectURL(url)
  }
}

async function download(title) {
  if (controller || !policyAllowed) return
  if (!await permitOffline()) { excludeOffline(); return }
  const persist = keep.checked
  controller = new AbortController()
  const signal = controller.signal
  get('save').disabled = keep.disabled = compact.disabled = true
  const shrink = compact.checked && !get('compact-option').hidden
  get('meter').hidden = get('pause').hidden = false
  get('meter').value = 0
  statusText.textContent = 'Загрузка…'
  try {
    const url = '/api/videos/' + id + '/file'
    const head = await publicFetch(url, {method:'HEAD',signal})
    const total = Number(head.headers.get('Content-Length'))
    const tag = head.headers.get('ETag')
    const type = head.headers.get('Content-Type')
    if (!head.ok || !Number.isSafeInteger(total) || total <= 0 || !type?.startsWith('video/')) throw Error()
    if (total > 100 * 1048576) {
      statusText.textContent = 'Видео больше 100 МБ'
      return
    }
    const owner = persist ? (await account())?.id : undefined
    let historyGeneration = 0
    if (owner) {
      const current = await fetch('/api/videos/' + id, {cache:'no-store', redirect:'error', signal})
      if (!current.ok) throw Error()
      historyGeneration = (await current.json()).historyGeneration ?? 0
    }
    const previous = persist && tag && await transaction(['titles'],'readonly', store => store('titles').get(id))
    if (previous?.partial && previous.owner !== owner) {
      statusText.textContent = 'Загрузку начал другой пользователь. Войдите в исходный аккаунт или удалите незавершённую копию.'
      return
    }
    let file = new Blob([], {type})
    if (previous?.partial && previous.tag === tag && previous.total === total && previous.owner === owner) {
      const part = await transaction(['files'],'readonly', store => store('files').get(id))
      if (part?.size === previous.size && part.size < total) file = part
    }
    get('meter').max = total
    while (file.size < total) {
      const end = tag ? Math.min(file.size + 1048576, total) - 1 : total - 1
      const headers = tag ? {Range:'bytes=' + file.size + '-' + end} : {}
      const response = await publicFetch(url, {headers, signal})
      const range = 'bytes ' + file.size + '-' + end + '/' + total
      if (tag ? response.status !== 206 || response.headers.get('ETag') !== tag ||
          response.headers.get('Content-Range') !== range : response.status !== 200) throw Error()
      const part = await response.blob()
      if (part.size !== end + 1 - file.size || signal.aborted) throw Error()
      file = new Blob([file,part], {type})
      get('meter').value = file.size
      if (persist && (!shrink || file.size < total)) await checkpoint(file, {id,title,owner,historyGeneration,tag,total,size:file.size,compact:shrink,
        saved:Date.now(),partial:file.size < total}, signal)
    }
    if (shrink && !signal.aborted) {
      statusText.textContent = 'Сжимаем видео. Оставьте вкладку открытой.'
      try { file = await compress(file,signal) }
      catch {
        statusText.textContent = signal.aborted ? 'Загрузка остановлена' : 'Не удалось сжать видео. Снимите отметку сжатия и сохраните оригинал.'
        return
      }
      if (persist && !signal.aborted) await checkpoint(file,{id,title,owner,historyGeneration,tag,total:file.size,size:file.size,
        saved:Date.now(),compressed:file.size<total,partial:false},signal)
    }
    if (signal.aborted) return
    if (!persist) {
      statusText.textContent = 'Доступно до закрытия вкладки'
      await playFile(file, null)
      return
    }
    get('offer').hidden = true
    statusText.textContent = 'Сохранено на устройстве'
  } catch (error) {
    statusText.textContent = signal.aborted ? 'Загрузка остановлена'
      : error.name === 'QuotaExceededError' ? 'Освободите место на устройстве'
      : 'Загрузка не завершена. Проверьте соединение и повторите.'
  } finally {
    controller = null
    get('save').disabled = keep.disabled = compact.disabled = false
    get('meter').hidden = get('pause').hidden = true
    await show()
  }
}

async function permitOffline() {
  let last = null
  try { last = localStorage.getItem('melltok_access_mode') } catch { /* Storage blocked */ }
  try {
    const response = await publicFetch('/api/auth/access-mode')
    if (!response.ok) throw Error()
    const mode = await response.json()
    const allowed = mode.closedAccess === false && mode.offlineAllowed === true
    try { localStorage.setItem('melltok_access_mode', allowed ? 'open' : 'closed') } catch { /* Storage blocked */ }
    return allowed
  } catch { return last === 'open' && !navigator.onLine }
}

function excludeOffline() {
  policyAllowed = false
  lock()
  get('offer').hidden = get('clear').hidden = true
  get('list').replaceChildren()
  get('info').textContent = ''
  statusText.textContent = 'Сохранение и просмотр без сети в закрытом режиме отключены.'
}

window.addEventListener('storage', e => {
  if (e.key === 'melltok_access_mode' && e.newValue === 'closed') excludeOffline()
})
document.addEventListener('visibilitychange', async () => {
  if (document.visibilityState === 'visible' && navigator.onLine && policyAllowed && !await permitOffline()) excludeOffline()
})

async function init() {
  policyAllowed = await permitOffline()
  if (!policyAllowed) { excludeOffline(); return }

  if (!navigator.onLine || location.pathname !== '/offline.html') {
    document.querySelector('h1').textContent = 'Нет соединения с MellTok'
    get('back').textContent = 'Повторить'
    get('back').href = location.href
  }
  db = await openLibrary()
  if (await show() || !Number.isSafeInteger(id) || id <= 0) return
  try {
    const response = await fetch('/api/videos/' + id, {credentials:'omit', cache:'no-store', redirect:'error'})
    const item = await response.json()
    if (!response.ok || item.id !== id || item.status !== 'ACTIVE' || item.processingStatus !== 'READY') throw Error()
    const title = item.caption?.trim().slice(0,100) || 'Видео №' + id
    get('title').textContent = title
    get('offer').hidden = false
    get('save').onclick = () => download(title)
  } catch { statusText.textContent = 'Ролик недоступен для сохранения' }
}
init().catch(() => { statusText.textContent = 'Браузер не разрешил доступ к хранилищу' })
