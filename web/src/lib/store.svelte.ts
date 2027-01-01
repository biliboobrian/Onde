import { SvelteSet } from 'svelte/reactivity'
import { watchErrors } from './errors'
import { get, post, put, del, session, type Mood, type Playlist, type Station, type Track, type User } from './api'

export interface Settings {
  youtube: boolean; soundcloud: boolean; audiomack: boolean; bandcamp: boolean; hearthis: boolean
  autoplay: boolean; crossfade: boolean; evenVolume: boolean; equalizer: boolean; eqGains: number[]
  theme: 'system' | 'dark' | 'light'; amoled: boolean; coverColors: boolean
  dailyMix: boolean; keepLikedOffline: boolean; offlineFallback: boolean; searches: string[]
  /** Radios en direct enregistrées, communes au site et à l'app Android. */
  stations: Station[]
}
const defaults: Settings = {
  youtube: true, soundcloud: true, audiomack: true, bandcamp: true, hearthis: true,
  autoplay: true, crossfade: true, evenVolume: true, equalizer: false, eqGains: [0, 0, 0, 0, 0],
  theme: 'dark', amoled: false, coverColors: true, dailyMix: true, keepLikedOffline: false, offlineFallback: true, searches: [], stations: [],
}

/** Réglages propres à cet appareil : la place disponible n'est pas la même partout. */
export const device = $state({
  cacheLimitMb: Number(localStorage.getItem('cacheLimitMb') ?? 1024),
  prefetchCount: Number(localStorage.getItem('prefetchCount') ?? 5),
  /** Faux : plus rien ne s'enregistre sur cet appareil. Se change par setStorage, dans cache.svelte.ts. */
  storage: localStorage.getItem('storage') !== '0',
  /** Volume du lecteur sur cet appareil, de 0 à 1. */
  volume: Math.min(1, Math.max(0, Number(localStorage.getItem('volume') ?? 1) || 0)),
})
// Les choix 10 et 20 n'existent plus : les appareils qui les avaient passent à 5.
if (device.prefetchCount > 5) { device.prefetchCount = 5; localStorage.setItem('prefetchCount', '5') }
export function setDevice(key: 'cacheLimitMb' | 'prefetchCount' | 'volume', value: number) { device[key] = value; localStorage.setItem(key, String(value)) }

export const app = $state({
  /** undefined tant que le serveur n'a pas répondu, null si personne n'est connecté. */
  user: undefined as User | null | undefined,
  settings: { ...defaults } as Settings,
  liked: new SvelteSet<string>(),
  pinned: new SvelteSet<string>(),
  blocked: [] as { key: string; label: string }[],
  playlists: [] as Playlist[],
  mixId: -1,
  importing: 0,
  preparing: false,
  filters: [] as { id: string; label: string }[],
  moods: [] as Mood[],
  online: navigator.onLine,
  toasts: [] as { id: number; text: string }[],
  /** Change à chaque modification de la bibliothèque : les écrans s'y abonnent pour se recharger. */
  version: 0,
})

let toastId = 0
export function toast(text: string) {
  const id = ++toastId
  app.toasts = [...app.toasts.slice(-2), { id, text }]
  setTimeout(() => { app.toasts = app.toasts.filter(t => t.id !== id) }, 4500)
}
/** Exécute une action et affiche son erreur au lieu de la laisser se perdre. */
export async function attempt<T>(action: () => Promise<T>): Promise<T | undefined> {
  try { return await action() } catch (e) { toast(e instanceof Error ? e.message : String(e)); return undefined }
}

function fill(set: SvelteSet<string>, ids: string[]) {
  const wanted = new Set(ids)
  for (const id of set) if (!wanted.has(id)) set.delete(id)
  for (const id of ids) set.add(id)
}

let timer = 0
export async function loadState() {
  clearTimeout(timer)
  try {
    const s = await get<any>('/api/state')
    app.settings = { ...defaults, ...s.settings }
    if (!Array.isArray(app.settings.stations)) app.settings.stations = []
    fill(app.liked, s.liked)
    fill(app.pinned, s.pinned)
    app.blocked = s.blocked
    app.mixId = s.mixId
    const busy = app.importing > 0 || app.preparing
    app.importing = s.importing
    app.preparing = s.preparing
    app.filters = s.filters
    for (const n of s.notices as string[]) toast(n)
    app.playlists = await get<Playlist[]>('/api/playlists')
    // Un import ou un trajet vient d'avancer : les écrans ouverts se rechargent.
    if (busy || s.notices.length) app.version++
    app.user = s.user
    if (s.user) watchErrors()
  } catch (e) {
    if (app.user === undefined) app.user = null
  }
  // Un travail de fond en cours se suit de près ; sinon un rafraîchissement lent suffit.
  if (app.user) timer = window.setTimeout(loadState, app.importing > 0 || app.preparing ? 8000 : 5 * 60_000)
}

export async function start() {
  session.expired = () => { app.user = null }
  window.addEventListener('online', () => { app.online = true; loadState() })
  window.addEventListener('offline', () => { app.online = false })
  document.addEventListener('visibilitychange', () => { if (!document.hidden && app.user) loadState() })
  try {
    const me = await get<{ user: User | null }>('/api/auth/me')
    if (!me.user) { app.user = null; return }
  } catch {
    // Sans réseau : l'état gardé par le service worker suffit pour écouter ce qui est en cache.
  }
  await loadState()
  if (app.user) get<Mood[]>('/api/moods').then(m => { app.moods = m }).catch(() => {})
}

export async function saveSetting<K extends keyof Settings>(key: K, value: Settings[K]) {
  app.settings[key] = value
  await attempt(() => put('/api/settings', { [key]: value }))
  if (key === 'keepLikedOffline' || ['youtube', 'soundcloud', 'audiomack', 'bandcamp', 'hearthis'].includes(key)) loadState()
}

export function changed() { app.version++; loadState() }

export async function toggleLike(track: Track) {
  const liked = !app.liked.has(track.id)
  if (liked) app.liked.add(track.id); else app.liked.delete(track.id)
  await attempt(() => post('/api/like', { track, liked }))
  changed()
}

export async function setOffline(track: Track, offline: boolean) {
  await attempt(() => post('/api/offline', { track, offline }))
  toast(offline ? 'Titre gardé hors-ligne' : 'Titre retiré du hors-ligne')
  changed()
}

export async function addToPlaylist(id: number, tracks: Track[]) {
  const r = await attempt(() => post<{ added: number }>(`/api/playlists/${id}/tracks`, { tracks }))
  if (!r) return
  toast(r.added === 0 ? 'Déjà dans la playlist' : r.added > 1 ? `${r.added} titres ajoutés` : 'Titre ajouté')
  changed()
}

export async function unblock(key: string) { await attempt(() => del(`/api/blocked?key=${encodeURIComponent(key)}`)); loadState() }

export function addSearch(query: string) {
  const list = [query, ...app.settings.searches.filter(s => s.toLowerCase() !== query.toLowerCase())].slice(0, 12)
  saveSetting('searches', list)
}

const MAX_STATIONS = 30
/** Enregistre ou retire une radio en direct. */
export function toggleStation(station: Station) {
  const saved = app.settings.stations
  if (saved.some(s => s.id === station.id)) {
    saveSetting('stations', saved.filter(s => s.id !== station.id))
    toast(`« ${station.name} » retirée de tes stations`)
  } else if (saved.length >= MAX_STATIONS) toast(`${MAX_STATIONS} stations au plus : retires-en une d'abord`)
  else {
    saveSetting('stations', [...saved, station])
    toast(`« ${station.name} » ajoutée à tes stations`)
  }
}

export async function logout() {
  await attempt(() => post('/api/auth/logout'))
  // La bibliothèque gardée pour le hors-ligne ne doit pas rester visible du compte suivant.
  await window.caches?.delete('onde-data').catch(() => {})
  localStorage.removeItem('queue')
  location.hash = ''
  location.reload()
}
