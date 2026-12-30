import { get, trackUrl, type Remote, type Track } from './api'
import { currentTrack, play, player, toggle } from './player.svelte'
import { toast } from './store.svelte'

export type Sheet =
  | null
  | { kind: 'track'; track: Track; playlist?: number; queueIndex?: number }
  | { kind: 'pick'; tracks: Track[] }
  | { kind: 'name'; title: string; value: string; action: string; done: (value: string) => void }
  | { kind: 'confirm'; title: string; text: string; action: string; done: () => void }
  | { kind: 'import' } | { kind: 'trip' } | { kind: 'sleep' } | { kind: 'eq' } | { kind: 'queue' }

function parse() {
  const parts = location.hash.replace(/^#\/?/, '').split('/')
  let arg = parts.slice(1).join('/')
  try { arg = decodeURIComponent(arg) } catch { /* adresse abîmée : gardée telle quelle */ }
  return { name: parts[0] || 'accueil', arg }
}

export const ui = $state({ route: parse(), sheet: null as Sheet, player: false, car: false })
/** La recherche survit aux allers-retours entre les écrans. */
export const search = $state({ query: '', filter: 'Songs', tracks: [] as Track[], playlists: [] as Remote[], albums: [] as Remote[], done: '', loading: false })

window.addEventListener('hashchange', () => { ui.route = parse(); ui.sheet = null; ui.player = false })
// Le bouton retour du téléphone referme le lecteur plein écran au lieu de quitter l'écran.
window.addEventListener('popstate', () => { ui.player = false })

export const go = (path: string) => { location.hash = `#/${path}` }
export const openRemote = (url: string) => go(`liste/${encodeURIComponent(url)}`)
export const openArtist = (name: string) => go(`artiste/${encodeURIComponent(name)}`)

export function openPlayer() {
  if (ui.player) return
  ui.player = true
  history.pushState({ player: true }, '')
}
export function closePlayer() { if (ui.player) history.back() }

/** Lance une liste ; toucher le titre déjà en cours ramène au lecteur au lieu de le recommencer. */
export function playFrom(tracks: Track[], index: number, options: { radio?: string | null; shuffle?: boolean } = {}) {
  if (!options.shuffle && tracks[index]?.id === currentTrack()?.id) {
    if (!player.playing) toggle()
    return openPlayer()
  }
  play(tracks, index, options)
}

export async function playPlaylist(id: number, shuffle = false) {
  try {
    const p = await get<{ tracks: Track[] }>(`/api/playlists/${id}`)
    if (p.tracks.length === 0) toast('Cette playlist est vide')
    else play(p.tracks, 0, { shuffle })
  } catch (e) { toast(e instanceof Error ? e.message : String(e)) }
}

export async function share(track: Track) {
  const url = trackUrl(track.id)
  try {
    if (navigator.share) await navigator.share({ title: `${track.title} · ${track.artist}`, url })
    else { await navigator.clipboard.writeText(url); toast('Lien copié') }
  } catch { /* partage annulé */ }
}
