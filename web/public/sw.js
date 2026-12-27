// Service worker d'Onde : sert l'audio mis en cache par la page (avec ou sans réseau), garde le site et les
// pochettes pour un usage hors ligne, et ressort la dernière réponse connue de la bibliothèque quand le serveur est injoignable.
const SHELL = 'onde-shell-v1'
const AUDIO = 'onde-audio'
const COVERS = 'onde-covers'
const DATA = 'onde-data'
// Lectures de la bibliothèque utiles sans réseau.
const OFFLINE_DATA = /^\/api\/(state|home|liked|library|moods|playlists(\/\d+)?)$/

self.addEventListener('install', () => self.skipWaiting())
self.addEventListener('activate', e => e.waitUntil(self.clients.claim()))

self.addEventListener('fetch', event => {
  const request = event.request
  const url = new URL(request.url)
  if (request.method !== 'GET' || url.origin !== location.origin) return
  if (url.pathname === '/api/audio') event.respondWith(audio(request, url))
  else if (url.pathname === '/api/cover') event.respondWith(cacheFirst(COVERS, request))
  else if (OFFLINE_DATA.test(url.pathname)) event.respondWith(networkFirst(DATA, request))
  else if (url.pathname.startsWith('/api/')) return
  else if (url.pathname.startsWith('/assets/')) event.respondWith(cacheFirst(SHELL, request))
  else event.respondWith(networkFirst(SHELL, request.mode === 'navigate' ? new Request('/') : request))
})

// Le lecteur demande des plages d'octets : on les découpe dans le fichier complet gardé en cache.
async function audio(request, url) {
  const cache = await caches.open(AUDIO)
  const hit = await cache.match(url.pathname + url.search)
  if (!hit) return fetch(request)
  const blob = await hit.blob()
  const type = hit.headers.get('Content-Type') || 'audio/mp4'
  const range = /^bytes=(\d*)-(\d*)$/.exec(request.headers.get('Range') || '')
  if (!range) return new Response(blob, { headers: { 'Content-Type': type, 'Content-Length': String(blob.size), 'Accept-Ranges': 'bytes' } })
  let start = range[1] === '' ? Math.max(0, blob.size - Number(range[2])) : Number(range[1])
  let end = range[1] !== '' && range[2] !== '' ? Math.min(Number(range[2]), blob.size - 1) : blob.size - 1
  if (start > end) return new Response(null, { status: 416, headers: { 'Content-Range': `bytes */${blob.size}` } })
  return new Response(blob.slice(start, end + 1, type), {
    status: 206,
    headers: { 'Content-Type': type, 'Content-Length': String(end - start + 1), 'Content-Range': `bytes ${start}-${end}/${blob.size}`, 'Accept-Ranges': 'bytes' },
  })
}

async function cacheFirst(name, request) {
  const cache = await caches.open(name)
  const hit = await cache.match(request)
  if (hit) return hit
  const response = await fetch(request)
  if (response.ok) cache.put(request, response.clone())
  return response
}

async function networkFirst(name, request) {
  const cache = await caches.open(name)
  try {
    const response = await fetch(request)
    if (response.ok) cache.put(request, response.clone())
    return response
  } catch (e) {
    const hit = await cache.match(request)
    if (hit) return hit
    throw e
  }
}
