const CACHE = 'melltok-offline-v9'
self.addEventListener('install', event => {
  event.waitUntil(caches.open(CACHE).then(cache => cache.addAll(['/offline.html','/mell-192.png','/offline.js'])))
})
self.addEventListener('activate', event => {
  event.waitUntil(caches.keys().then(keys => Promise.all(keys
    .filter(key => key.startsWith('melltok-offline-') && key !== CACHE)
    .map(key => caches.delete(key)))).then(() => self.clients.claim()))
})
self.addEventListener('fetch', event => {
  const request = event.request
  const url = new URL(request.url)
  if (request.method !== 'GET' || url.origin !== self.location.origin ||
      url.pathname.startsWith('/api/') || request.headers.has('Range')) return
  if (request.mode === 'navigate') {
    event.respondWith(fetch(request).then(response => {
      if (response.status >= 500) throw Error('unavailable')
      return response
    }).catch(() => caches.match('/offline.html')))
  } else if (url.pathname === '/mell-192.png' || url.pathname === '/offline.js') {
    event.respondWith(caches.match(url.pathname).then(file => file || fetch(request)))
  }
})
