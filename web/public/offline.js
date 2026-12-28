'use strict'
const get = id => document.getElementById(id)
const player = document.querySelector('video')
const statusText = get('status')
const id = Number(new URLSearchParams(location.search).get('save'))
const mb = bytes => (bytes / 1048576).toFixed(1) + ' МБ'
let db, playing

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
  player.pause()
  if (player.src) URL.revokeObjectURL(player.src)
  player.removeAttribute('src')
  player.load()
  player.hidden = true
  playing = null
}

async function show() {
  const rows = await transaction(['titles'], 'readonly', store => store('titles').getAll())
  get('info').textContent = rows.length ? 'Занято ' + mb(rows.reduce((n,r) => n + r.size, 0))
    : 'Здесь появятся ролики, которые вы сохраните через меню «Поделиться».'
  get('list').replaceChildren()
  for (const row of rows.sort((a,b) => b.saved - a.saved)) {
    const article = document.createElement('article')
    const play = document.createElement('button')
    play.textContent = '▶  ' + row.title
    const size = document.createElement('small')
    size.textContent = mb(row.size)
    play.append(size)
    play.onclick = async () => {
      try {
        const file = await transaction(['files'], 'readonly', store => store('files').get(row.id))
        stop()
        player.src = URL.createObjectURL(file)
        playing = row.id
        player.hidden = false
        player.scrollIntoView({block:'nearest'})
        await player.play()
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
        if (playing === row.id) stop()
        statusText.textContent = 'Копия удалена'
        await show()
      } catch { statusText.textContent = 'Не удалось удалить копию' }
    }
    article.append(play, remove)
    get('list').append(article)
  }
  return rows.some(row => row.id === id)
}

async function download(title) {
  get('save').disabled = true
  statusText.textContent = 'Загрузка…'
  try {
    const response = await fetch('/api/videos/' + id + '/file', {credentials:'omit', cache:'no-store', redirect:'error'})
    const size = Number(response.headers.get('Content-Length'))
    if (response.status !== 200 || !size || !response.headers.get('Content-Type')?.startsWith('video/'))
      throw Error('unavailable')
    if (size > 100 * 1048576) {
      await response.body?.cancel()
      statusText.textContent = 'Видео больше 100 МБ'
      return
    }
    const file = await response.blob()
    if (file.size !== size) throw Error('incomplete')
    await transaction(['titles','files'], 'readwrite', store => {
      store('files').put(file, id)
      return store('titles').put({id, title, size, saved:Date.now()}, id)
    })
    get('offer').hidden = true
    statusText.textContent = 'Сохранено на устройстве'
    await show()
  } catch (error) {
    statusText.textContent = error.name === 'QuotaExceededError' ? 'Освободите место на устройстве' : 'Загрузка не завершена. Проверьте соединение и повторите.'
  } finally { get('save').disabled = false }
}

async function init() {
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
