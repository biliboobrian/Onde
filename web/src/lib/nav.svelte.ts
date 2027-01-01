import { get, trackUrl, type Remote, type Track } from './api'
import { currentTrack, play, player, toggle } from './player.svelte'
import { standalone } from './install.svelte'
import { toast } from './store.svelte'

export type Sheet =
  | null
  | { kind: 'track'; track: Track; playlist?: number; queueIndex?: number }
  | { kind: 'pick'; tracks: Track[] }
  | { kind: 'name'; title: string; value: string; action: string; done: (value: string) => void }
  | { kind: 'confirm'; title: string; text: string; action: string; done: () => void }
  | { kind: 'news'; since?: string }
  | { kind: 'exit' } | { kind: 'mic' } | { kind: 'import' } | { kind: 'trip' } | { kind: 'sleep' } | { kind: 'eq' } | { kind: 'queue' }

function parse() {
  const parts = location.hash.replace(/^#\/?/, '').split('/')
  let arg = parts.slice(1).join('/')
  try { arg = decodeURIComponent(arg) } catch { /* adresse abîmée : gardée telle quelle */ }
  return { name: parts[0] || 'accueil', arg }
}

export const ui = $state({ route: parse(), sheet: null as Sheet, player: false, car: false })
/** La recherche survit aux allers-retours entre les écrans. */
export const search = $state({ query: '', filter: 'Songs', tracks: [] as Track[], playlists: [] as Remote[], albums: [] as Remote[], done: '', loading: false })

/**
 * Sur Android, le bouton retour ferme l'application installée (et coupe la musique) une fois l'historique épuisé.
 * La toute première page sert donc de palier de sortie : on n'y reste jamais, et y revenir par le bouton retour
 * demande confirmation. Le navigateur ignore les pages empilées sans geste de l'utilisateur, d'où l'empilement
 * au premier toucher plutôt qu'à l'ouverture.
 */
if (standalone && /android/i.test(navigator.userAgent) && history.length === 1) history.replaceState({ exit: true }, '')
const atExit = () => history.state?.exit === true
function leaveExit(e: Event) {
  if (atExit() && !(e.target as Element | null)?.closest?.('[data-quit]')) history.pushState(null, '')
}
window.addEventListener('click', leaveExit, true)
window.addEventListener('keydown', leaveExit, true)

export function quit() {
  ui.sheet = null
  window.close()
  // Le navigateur a refusé de fermer la fenêtre : un second appui sur retour le fera.
  setTimeout(() => toast('Appuie encore sur retour pour quitter'), 300)
}

window.addEventListener('hashchange', () => { ui.route = parse(); ui.sheet = atExit() ? { kind: 'exit' } : null; ui.player = false })
// Le bouton retour du téléphone referme ce qui est ouvert par-dessus l'écran (lecteur plein écran, file d'attente,
// menu d'un titre…) au lieu de changer d'écran : chacun pose sa propre page dans l'historique.
window.addEventListener('popstate', () => {
  const state = history.state
  // Page d'un panneau refermé autrement que par retour (un de ses boutons a changé d'écran) : on l'enjambe.
  if (state?.sheet && !ui.sheet) return history.back()
  ui.player = state?.player === true
  if (atExit()) ui.sheet = { kind: 'exit' }
  else if (!state?.sheet) ui.sheet = null
})
$effect.root(() => {
  $effect(() => {
    const open = ui.sheet !== null && ui.sheet.kind !== 'exit'
    const entry = history.state?.sheet === true
    // Sur le palier de sortie, rien ne s'empile sans geste (voir plus haut) : le panneau se ferme alors à la main.
    if (open && !entry && !atExit()) history.pushState({ sheet: true, player: ui.player }, '')
    else if (!ui.sheet && entry) history.back()
  })
})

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
