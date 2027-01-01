import { report } from './errors'

export interface Track {
  id: string; title: string; artist: string; duration: number; cover: string; key: string
  likedAt: number; offline: boolean; playedAt: number; plays: number
}
export interface Playlist { id: number; name: string; offline: boolean; count: number; cover: string }
/** Radio en direct : un flux continu, lu directement par le navigateur. `hls` : flux découpé en segments (m3u8). */
export interface Station { id: string; name: string; url: string; logo: string; detail: string; hls: boolean }
/** Les stations ont un identifiant « live:… » : ce ne sont pas des titres. */
export const isStation = (id: string) => id.startsWith('live:')
export interface Remote { url: string; name: string; author: string; cover: string }
export interface User { id: number; name: string; admin: boolean }
export interface Mood { name: string; hue: number; seeds: string[] }

/** Appelé quand le serveur ne reconnaît plus la session. */
export const session = { expired: () => {} }

async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  let r: Response
  try {
    r = await fetch(path, {
      method, credentials: 'same-origin',
      headers: { 'X-Onde': '1', ...(body === undefined ? {} : { 'Content-Type': 'application/json' }) },
      body: body === undefined ? undefined : typeof body === 'string' ? body : JSON.stringify(body),
    })
  } catch (e) {
    // Hors ligne, c'est attendu ; en ligne, le serveur ou la route vers lui a un problème.
    if (navigator.onLine) report('connexion', 'Serveur injoignable', `${method} ${path.split('?')[0]} · ${e instanceof Error ? e.message : e}`)
    throw new Error('Pas de réseau : le serveur est injoignable')
  }
  const text = await r.text()
  let json: any = {}
  try { json = text ? JSON.parse(text) : {} } catch { /* page d'erreur d'un relais */ }
  if (r.status === 401 && !path.startsWith('/api/auth/')) session.expired()
  if (r.status >= 500) report('connexion', `Le serveur a répondu ${r.status}`, `${method} ${path.split('?')[0]}${json.error ? ` · ${json.error}` : ''}`)
  if (!r.ok) throw new Error(json.error ?? `Le serveur a répondu ${r.status}`)
  return json as T
}

export const get = <T>(path: string) => call<T>('GET', path)
export const post = <T = {}>(path: string, body: unknown = {}) => call<T>('POST', path, body)
export const put = <T = {}>(path: string, body: unknown) => call<T>('PUT', path, body)
export const patch = <T = {}>(path: string, body: unknown) => call<T>('PATCH', path, body)
export const del = <T = {}>(path: string) => call<T>('DELETE', path)

export const q = encodeURIComponent
export const audioUrl = (id: string) => `/api/audio?id=${q(id)}`
/** Les pochettes passent par le serveur : elles se gardent hors ligne et leur couleur peut être lue. */
export const coverUrl = (url: string | null | undefined) => (url ? `/api/cover?u=${q(url)}` : '')

/** Les logos des stations viennent de partout : le navigateur les charge lui-même, s'ils sont en https. */
export const logoUrl = (url: string | null | undefined) => (url?.startsWith('https://') ? url : '')
/** Image d'un titre ou d'une station. */
export const artUrl = (t: Track) => (isStation(t.id) ? logoUrl(t.cover) : coverUrl(t.cover))

export function formatTime(seconds: number) {
  const s = Math.max(0, Math.floor(seconds))
  const two = (n: number) => String(n).padStart(2, '0')
  return s >= 3600 ? `${Math.floor(s / 3600)}:${two(Math.floor(s / 60) % 60)}:${two(s % 60)}` : `${Math.floor(s / 60)}:${two(s % 60)}`
}
export const titles = (n: number) => (n > 1 ? `${n} titres` : `${n} titre`)
export function countLabel(tracks: Track[]) {
  const minutes = Math.floor(tracks.reduce((sum, t) => sum + t.duration, 0) / 60)
  return `${titles(tracks.length)} · ${minutes >= 60 ? `${Math.floor(minutes / 60)} h ${String(minutes % 60).padStart(2, '0')}` : `${minutes} min`}`
}
export const sourceName = (id: string) =>
  id.startsWith('sc:') || id.includes('soundcloud.com/') ? 'SoundCloud' : id.startsWith('am:') || id.includes('audiomack.com/') ? 'Audiomack'
    : id.startsWith('bc:') || id.includes('bandcamp.com/') ? 'Bandcamp' : id.startsWith('ha:') || id.includes('hearthis.at/') ? 'hearthis.at' : 'YouTube'
/** Adresse publique d'un titre, pour le partager. */
export function trackUrl(id: string) {
  const p = id.split(':')
  if (id.startsWith('sc:')) return `https://soundcloud.com/${p[1]}/${p[2]}`
  if (id.startsWith('am:')) return `https://audiomack.com/${p[2]}/song/${p[3]}`
  if (id.startsWith('bc:')) return `https://${p[1]}.bandcamp.com/track/${p[2]}`
  if (id.startsWith('ha:')) return `https://hearthis.at/${p[1]}/${p[2]}/`
  return `https://www.youtube.com/watch?v=${id}`
}
/** Sans accents ni majuscules, pour chercher dans une liste. */
export const plain = (s: string) => s.toLowerCase().normalize('NFD').replace(/\p{Mn}+/gu, '')
export function matches(track: Track, query: string) {
  const text = plain(`${track.title} ${track.artist}`)
  return plain(query).split(/[^\p{L}\p{N}]+/u).filter(Boolean).every(w => text.includes(w))
}
