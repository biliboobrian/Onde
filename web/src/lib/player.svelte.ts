import { artUrl, audioUrl, get, isStation, post, q, type Station, type Track } from './api'
import { report } from './errors'
import { cached, prefetch, setCurrent, touch } from './cache.svelte'
import { app, attempt, device, loadState, setDevice, toast } from './store.svelte'

export interface Entry { uid: number; track: Track }
/** Minuteur de sommeil : une heure d'arrêt, ou la fin du titre en cours. */
export type Sleep = null | { at: number } | 'end'

export const player = $state({
  queue: [] as Entry[],
  index: 0,
  playing: false,
  loading: false,
  position: 0,
  duration: 0,
  /** 0 : aucune répétition, 1 : toute la file, 2 : le titre en cours. */
  repeat: 0 as 0 | 1 | 2,
  shuffled: false,
  /** Nom de la radio en cours, ou null si la file est une simple liste. */
  radio: null as string | null,
  radioLoading: false,
  sleep: null as Sleep,
  /** Radio en direct lancée en dernier : elle occupe une entrée de la file, voir currentStation. */
  station: null as Station | null,
  /** Titre que la radio en direct annonce diffuser, quand elle le dit. */
  liveTitle: null as string | null,
})

export const currentTrack = (): Track | undefined => player.queue[player.index]?.track
/** La radio en direct en cours, s'il y en a une : un flux sans début ni fin, ni position ni titre suivant. */
export const currentStation = (): Station | null => {
  const s = player.station
  return s && currentTrack()?.id === s.id ? s : null
}

const FADE = 6
export const EQ_BANDS = [60, 230, 910, 3600, 14000]
export const EQ_PRESETS: [string, number[]][] = [
  ['Neutre', [0, 0, 0, 0, 0]], ['Voiture', [5, -1, 0, 3, 4]], ['Basses', [6, 3, 0, 0, 0]],
  ['Voix', [-3, 0, 3, 3, 0]], ['Aigus', [0, 0, 0, 3, 5]], ['Nuit', [-5, -1, 0, 0, -2]],
]

// Deux lecteurs : pendant un fondu, la fin d'un titre et le début du suivant jouent ensemble.
const els = [new Audio(), new Audio()]
let active = 0
const el = () => els[active]
let uid = 0
let fade: number | null = null
/** Ordre d'origine de la file quand la lecture aléatoire est active. */
let original: number[] | null = null
let listened = 0
let lastTick = 0
let marked = false
let errors = 0
let extending = false
/** La file s'est terminée en attendant des titres similaires : la lecture reprend à leur arrivée. */
let waitingForMore = false
let sleepTimer = 0
/** Au-delà de 12 minutes, un titre est « long » : c'est la limite de l'onglet « Titres longs » de la recherche. */
const LONG = 12 * 60
/** Secondes avant la fin d'un titre où le suivant commence à se charger sur le lecteur au repos. */
const AHEAD = 30
/** Entrée de la file déjà chargée sur le lecteur au repos, prête à démarrer sans attente. */
let preloaded: number | null = null
/** Fondu en cours : de quoi revenir au titre précédent si le lecteur qui prend le relais est arrêté. */
let fading: { next: number; previous: number; fromLevel: number } | null = null
/**
 * Le navigateur a arrêté le second lecteur (Chrome sur Android le fait quand l'app n'est pas à l'écran) : jusqu'au
 * retour dans l'app, les titres s'enchaînent sur le seul lecteur en cours, sans fondu ni préchargement.
 */
let relayBlocked = false
document.addEventListener('visibilitychange', () => { if (!document.hidden && relayBlocked) relayBlocked = fadeBlocked = false })
let saveTimer = 0

// --- Radios en direct ---
// Un lecteur à part : l'égaliseur rend muet un flux venu d'un autre site, et ce lecteur n'y est jamais relié.
const live = new Audio()
live.preload = 'none'
let liveErrors = 0
/** Une page en https ne peut lire que des flux en https. */
export const secureOnly = location.protocol === 'https:'
/** Ce navigateur lit-il les flux découpés en segments (m3u8) ? */
export const hlsOk = live.canPlayType('application/vnd.apple.mpegurl') !== ''
function stopLive() {
  if (!live.getAttribute('src')) return
  live.pause()
  live.removeAttribute('src')
  live.load()
  clearInterval(titleTimer)
  titleFor = ''
  setLiveTitle(null)
}
// Le navigateur ne voit pas le titre annoncé dans le flux : le serveur le lit, on le lui redemande de temps en temps.
let titleFor = ''
let titleTimer = 0
function setLiveTitle(title: string | null) {
  if (player.liveTitle === title) return
  player.liveTitle = title
  announce()
}
async function refreshTitle() {
  const s = currentStation()
  // Un flux découpé en segments n'annonce pas ses titres de cette façon.
  if (!s || s.hls || !player.playing || !app.online) return
  try {
    const r = await fetch(`/api/stations/now?url=${q(s.url)}&name=${q(s.name)}`)
    if (r.ok && currentStation()?.id === s.id) setLiveTitle((await r.json()).title || null)
  } catch { /* pas de titre cette fois : le prochain passage réessaiera */ }
}
function startLive(station: Station) {
  if (titleFor !== station.id) { titleFor = station.id; setLiveTitle(null) }
  clearInterval(titleTimer)
  titleTimer = window.setInterval(refreshTitle, 25_000)
  live.src = station.url
  live.volume = device.volume
  live.play().catch(e => {
    if (e?.name !== 'NotAllowedError' || currentStation()?.id !== station.id) return
    report('autorisation', 'Lecture refusée par le navigateur', `Radio en direct · ${station.name}`)
    player.loading = false
    player.playing = false
  })
}
function liveFailed() {
  const s = currentStation()
  if (!s || !live.getAttribute('src')) return
  // Un flux qui décroche se reprend de lui-même, trois fois au plus.
  if (app.online && ++liveErrors <= 3) {
    player.loading = true
    setTimeout(() => { if (currentStation()?.id === s.id && live.getAttribute('src')) startLive(s) }, 2000)
    return
  }
  stopLive()
  player.loading = false
  player.playing = false
  report(app.online ? 'son' : 'connexion', app.online ? 'Radio en direct injoignable' : 'Radio en direct interrompue : plus de réseau', `${s.name} · ${s.url.split('/')[2] ?? ''}${s.hls ? ' · flux découpé' : ''}`)
  toast(app.online ? `« ${s.name} » ne répond pas` : 'Pas de réseau : la radio en direct s\'arrête')
}
live.addEventListener('playing', () => { if (currentStation()) { player.loading = false; player.playing = true; liveErrors = 0; refreshTitle() } })
live.addEventListener('waiting', () => { if (currentStation()) player.loading = true })
live.addEventListener('pause', () => { if (currentStation() && live.getAttribute('src')) player.playing = false })
live.addEventListener('error', liveFailed)
live.addEventListener('ended', liveFailed)

// --- Déblocage du second lecteur ---
// Sur mobile, un lecteur ne peut démarrer seul que s'il a déjà été lancé par un geste : sans cela, le fondu
// vers le titre suivant est refusé par le navigateur et la lecture s'arrête en silence.
let primed = false
/** Le navigateur a refusé le second lecteur : les titres s'enchaînent sans fondu jusqu'à son déblocage. */
let fadeBlocked = false
let silence: string | null = null
function silentClip() {
  if (silence) return silence
  const samples = 2205
  const v = new DataView(new ArrayBuffer(44 + samples * 2))
  const text = (at: number, s: string) => { for (let i = 0; i < s.length; i++) v.setUint8(at + i, s.charCodeAt(i)) }
  text(0, 'RIFF'); v.setUint32(4, 36 + samples * 2, true); text(8, 'WAVEfmt '); v.setUint32(16, 16, true)
  v.setUint16(20, 1, true); v.setUint16(22, 1, true); v.setUint32(24, 44100, true); v.setUint32(28, 88200, true)
  v.setUint16(32, 2, true); v.setUint16(34, 16, true); text(36, 'data'); v.setUint32(40, samples * 2, true)
  return (silence = URL.createObjectURL(new Blob([v], { type: 'audio/wav' })))
}
/** À appeler quand la lecture démarre : si un geste de l'utilisateur est en cours, le lecteur au repos est débloqué. */
function prime() {
  const other = els[1 - active]
  if (primed || fade !== null || other.getAttribute('src')) return
  const clip = silentClip()
  other.src = clip
  other.play().then(() => { primed = true; fadeBlocked = false }).catch(() => {}).finally(() => {
    if (other.getAttribute('src') === clip) { other.pause(); other.removeAttribute('src') }
  })
}
/** Lance [a] ; si le navigateur refuse, l'écran l'indique au lieu d'afficher une lecture qui n'a pas lieu. */
function start(a: HTMLAudioElement) {
  a.play().catch(e => {
    if (e?.name !== 'NotAllowedError' || a !== el()) return
    report('autorisation', 'Lecture refusée par le navigateur', describe())
    player.loading = false
    player.playing = false
  })
  prime()
}

/** Le titre en cours, pour situer une erreur. */
function describe() {
  const t = currentTrack()
  return t ? `${t.title} · ${t.artist} (${t.id})` : 'aucun titre'
}
const MEDIA_ERRORS: Record<number, string> = { 1: 'chargement abandonné', 2: 'réseau', 3: 'décodage', 4: 'source refusée ou format non lu' }

// --- Volume homogène ---
const lufs = new Map<string, number | null>()
/** Même règle que l'app Android : tous les titres ramenés à -16 LUFS, sans jamais amplifier. */
function level(id: string) {
  if (!app.settings.evenVolume) return device.volume
  return device.volume * Math.min(1, Math.max(0.1, 10 ** ((-16 - (lufs.get(id) ?? -10)) / 20)))
}
/** Règle le volume du lecteur sur cet appareil, de 0 à 1 ; il s'ajoute au volume homogène. */
export function setVolume(value: number) {
  setDevice('volume', Math.min(1, Math.max(0, value)))
  live.volume = device.volume
  const t = currentTrack()
  // Pendant un fondu, les deux lecteurs suivent déjà le volume pas à pas.
  if (t && fade === null && !currentStation()) el().volume = level(t.id)
}
async function measure(id: string, again = true) {
  if (typeof lufs.get(id) === 'number') return
  try {
    const r = await get<{ lufs: number | null }>(`/api/loudness?id=${encodeURIComponent(id)}`)
    lufs.set(id, r.lufs)
    if (r.lufs !== null && currentTrack()?.id === id && fade === null) el().volume = level(id)
    // Le serveur mesure le volume une fois le titre téléchargé : un second essai le trouve.
    else if (r.lufs === null && again) setTimeout(() => { if (currentTrack()?.id === id) measure(id, false) }, 20_000)
  } catch { /* sans réseau : volume habituel */ }
}

// --- Égaliseur ---
let ctx: AudioContext | null = null
let filters: BiquadFilterNode[] = []
let headroom: GainNode | null = null
/** Applique les réglages. Le circuit audio n'est créé que si l'égaliseur sert : sans lui, la lecture en arrière-plan est plus fiable sur mobile. */
export function applyEq() {
  const s = app.settings
  if (!s.equalizer && !ctx) return
  if (!ctx) {
    ctx = new AudioContext()
    headroom = ctx.createGain()
    filters = EQ_BANDS.map(f => { const b = ctx!.createBiquadFilter(); b.type = 'peaking'; b.frequency.value = f; b.Q.value = 0.9; return b })
    let node: AudioNode = headroom
    for (const f of filters) { node.connect(f); node = f }
    node.connect(ctx.destination)
    for (const a of els) ctx.createMediaElementSource(a).connect(headroom)
  }
  const gains = s.equalizer ? s.eqGains : [0, 0, 0, 0, 0]
  filters.forEach((f, i) => { f.gain.value = gains[i] ?? 0 })
  // Le niveau général baisse d'autant que la bande la plus poussée, pour que le son ne sature jamais.
  headroom!.gain.value = 10 ** (-Math.max(0, ...gains) / 20)
  ctx.resume().catch(() => {})
}

// --- Lecture ---
function nextIndex(): number | null {
  if (player.index + 1 < player.queue.length) return player.index + 1
  return player.repeat === 1 && player.queue.length > 0 ? 0 : null
}

function stopFade() {
  if (fade === null) return
  clearInterval(fade)
  fade = null
  fading = null
  const other = els[1 - active]
  other.pause()
  other.removeAttribute('src')
  const t = currentTrack()
  if (t) el().volume = level(t.id)
}

/**
 * Charge d'avance le titre suivant sur le lecteur au repos. Écran éteint, le téléphone gèle la page dès que plus
 * rien ne joue : si le titre suivant mettait quelques secondes à arriver, la lecture ne reprenait qu'au retour
 * dans l'app. Chargé avant la fin du titre en cours, il démarre à l'instant où celui-ci se termine.
 */
function preload(index: number) {
  const entry = player.queue[index]
  if (!entry || preloaded === entry.uid || relayBlocked) return
  preloaded = entry.uid
  els[1 - active].src = audioUrl(entry.track.id)
}
function dropPreload() {
  if (preloaded === null) return
  preloaded = null
  els[1 - active].removeAttribute('src')
}

function load(index: number, autoplay = true, at = 0) {
  stopFade()
  const entry = player.queue[index]
  if (!entry) return
  const t = entry.track
  player.index = index
  listened = 0
  marked = false
  waitingForMore = false
  const station = currentStation()
  if (station) {
    dropPreload()
    for (const a of els) { a.pause(); a.removeAttribute('src') }
    stopLive()
    player.position = 0
    player.duration = 0
    player.loading = autoplay
    player.playing = false
    if (autoplay) startLive(station)
    return trackChanged()
  }
  stopLive()
  if (autoplay && at === 0 && preloaded === entry.uid && !els[1 - active].error) return handoff(index)
  dropPreload()
  const a = el()
  a.src = audioUrl(t.id)
  a.volume = level(t.id)
  if (at > 0) a.addEventListener('loadedmetadata', () => { a.currentTime = at }, { once: true })
  player.position = at
  player.duration = t.duration
  player.loading = autoplay
  if (autoplay) {
    if (app.settings.equalizer) applyEq()
    start(a)
  }
  trackChanged()
}

/** Passe au titre déjà chargé sur le lecteur au repos, qui devient le lecteur actif. */
function handoff(index: number) {
  const from = el()
  from.pause()
  from.removeAttribute('src')
  active = 1 - active
  preloaded = null
  const to = el()
  const t = player.queue[index].track
  to.volume = level(t.id)
  player.position = 0
  player.duration = t.duration
  player.loading = true
  if (app.settings.equalizer) applyEq()
  to.play().catch(e => {
    if (e?.name !== 'NotAllowedError' || el() !== to || player.index !== index) return
    // Second lecteur refusé par le navigateur : le titre se charge sur le premier, comme avant.
    to.removeAttribute('src')
    active = 1 - active
    load(index)
  })
  trackChanged()
}

/** Le lecteur qui prenait le relais n'a pas pu jouer : le titre en cours va jusqu'au bout sur le sien, qui enchaînera lui-même. */
function abortFade() {
  const f = fading
  if (fade === null || !f) return
  clearInterval(fade)
  fade = null
  fading = null
  el().removeAttribute('src')
  active = 1 - active
  const from = el()
  from.volume = f.fromLevel
  fadeBlocked = relayBlocked = true
  report('son', 'Fondu enchaîné interrompu par le navigateur', `${document.hidden ? 'App en arrière-plan' : 'App à l\'écran'} · ${describe()}`)
  if (from.ended) return load(f.next)
  player.index = f.previous
  trackChanged()
}

function startFade(next: number) {
  const from = el()
  const fromLevel = from.volume
  const previous = player.index
  active = 1 - active
  const to = el()
  const t = player.queue[next].track
  player.index = next
  listened = 0
  marked = false
  if (preloaded !== player.queue[next].uid) to.src = audioUrl(t.id)
  preloaded = null
  // Jamais tout à fait muet : hors de l'écran, Chrome arrête aussitôt un lecteur qui démarre sans son.
  to.volume = level(t.id) * 0.05
  to.play().catch(e => {
    if (e?.name === 'NotAllowedError' && el() === to && player.index === next) abortFade()
  })
  fading = { next, previous, fromLevel }
  const started = performance.now()
  fade = window.setInterval(() => {
    const k = Math.min(1, (performance.now() - started) / (FADE * 1000))
    from.volume = fromLevel * (1 - k)
    to.volume = level(t.id) * Math.max(0.05, k)
    if (k >= 1) stopFade()
  }, 100)
  trackChanged()
}

/** Ce que l'écran verrouillé et les commandes du système affichent ; pour une radio, le titre qu'elle annonce. */
function announce() {
  if (!('mediaSession' in navigator)) return
  const t = currentTrack()
  const title = currentStation() ? player.liveTitle : null
  navigator.mediaSession.metadata = t
    ? new MediaMetadata({ title: title ?? t.title, artist: title ? t.title : t.artist, artwork: artUrl(t) ? [{ src: artUrl(t), sizes: '512x512' }] : [] })
    : null
}

function trackChanged() {
  const t = currentTrack()
  const station = currentStation()
  setCurrent(t && !station ? t.id : null)
  if (t && !station) measure(t.id)
  announce()
  queueChanged()
}

function queueChanged() {
  // Une radio en direct ne se précharge pas, ne se prolonge pas et ne remplace pas la file gardée pour la prochaine visite.
  if (currentStation()) return
  // Le titre en cours puis les suivants : tout ce qui va jouer se garde sur l'appareil. Les titres longs (sets,
  // albums entiers) pèsent des dizaines de Mo : ils ne sont pas préchargés, seul celui qui est lu est gardé.
  const ahead = player.queue.slice(player.index, player.index + 1 + device.prefetchCount)
    .filter((e, i) => i === 0 || e.track.duration <= LONG).map(e => e.track.id)
  if (!(navigator as any).connection?.saveData) prefetch(ahead)
  save()
  extend()
}

/** Prolonge la file avec des titres similaires au dernier, pour une radio ou quand la lecture automatique est active. */
async function extend() {
  if (extending || player.queue.length === 0 || !app.online || currentStation()) return
  if (player.radio === null && !app.settings.autoplay) return
  if (player.queue.length - player.index > 3) return
  extending = true
  try {
    const last = player.queue[player.queue.length - 1].track
    const fresh = await post<Track[]>('/api/radio/similar', { track: last, known: player.queue.map(e => e.track.key) })
    if (fresh.length > 0) {
      player.queue.push(...fresh.slice(0, 25).map(track => ({ uid: ++uid, track })))
      if (waitingForMore) load(player.index + 1)
      else queueChanged()
    }
  } catch { /* la file reste telle quelle */ } finally {
    extending = false
  }
}

function ended() {
  if (player.sleep === 'end') { setSleep(null); player.playing = false; return }
  if (player.repeat === 2) { el().currentTime = 0; start(el()); return }
  const next = nextIndex()
  if (next !== null) return load(next)
  player.playing = false
  waitingForMore = extending
}

function failed() {
  const t = currentTrack()
  if (!t || !el().getAttribute('src')) return
  player.loading = false
  const cause = el().error
  report(app.online ? 'son' : 'connexion', app.online ? `Lecture impossible (${MEDIA_ERRORS[cause?.code ?? 0] ?? 'erreur inconnue'})` : 'Lecture interrompue : plus de réseau',
    `${describe()}${cause?.message ? ` · ${cause.message}` : ''}`)
  if (!app.online) {
    // Sans réseau, on passe aux titres disponibles au lieu de s'arrêter.
    const next = app.settings.offlineFallback ? player.queue.findIndex((e, i) => i > player.index && cached.has(e.track.id)) : -1
    if (next >= 0) return load(next)
    player.playing = false
    return toast('Pas de réseau, et la suite de la file n\'est pas en cache')
  }
  toast(`Lecture impossible : ${t.title}`)
  const next = nextIndex()
  if (++errors < 3 && next !== null) load(next)
  else player.playing = false
}

els.forEach((a, i) => {
  a.preload = 'auto'
  a.addEventListener('timeupdate', () => {
    if (i !== active) return
    player.position = a.currentTime
    if (Number.isFinite(a.duration) && a.duration > 0) player.duration = a.duration
    const now = performance.now()
    if (!a.paused && now - lastTick < 2000) listened += (now - lastTick) / 1000
    lastTick = now
    const t = currentTrack()
    // Dix secondes d'écoute réelle : le titre compte dans l'historique, et sa date de cache est repoussée.
    if (t && !marked && listened >= 10) {
      marked = true
      touch(t.id)
      // L'accueil et l'historique se rechargent : le titre y apparaît tout de suite.
      post('/api/played', { track: t }).then(() => { app.version++ }).catch(() => {})
    }
    const left = a.duration - a.currentTime
    const next = nextIndex()
    if (next !== null && fade === null && left <= AHEAD && left > 0 && player.repeat !== 2 && player.sleep !== 'end') preload(next)
    if (app.settings.crossfade && !fadeBlocked && fade === null && next !== null && player.repeat !== 2 && player.sleep !== 'end'
      && a.duration > 30 && left <= FADE && left > 0.5 && !a.paused) startFade(next)
    if (Math.floor(a.currentTime) % 5 === 0) save()
  })
  a.addEventListener('playing', () => { if (i === active) { player.loading = false; player.playing = true; errors = 0 } })
  a.addEventListener('waiting', () => { if (i === active) player.loading = true })
  a.addEventListener('play', () => { if (i === active) player.playing = true })
  a.addEventListener('pause', () => {
    if (i !== active || a.ended) return
    // Aucune de nos pauses n'arrive pendant un fondu : c'est le navigateur qui a arrêté le lecteur qui démarrait.
    if (fade !== null && fading) return abortFade()
    player.playing = false
  })
  a.addEventListener('ended', () => { if (i === active) ended() })
  a.addEventListener('error', () => { if (i === active) failed() })
})

function entries(tracks: Track[]): Entry[] { return tracks.map(track => ({ uid: ++uid, track })) }
function shuffle<T>(list: T[]): T[] {
  const a = [...list]
  for (let i = a.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [a[i], a[j]] = [a[j], a[i]] }
  return a
}

/** Lance une radio en direct : elle remplace la file, comme dans l'app Android. */
export function playStation(station: Station) {
  if (secureOnly && !station.url.startsWith('https://')) return toast(`« ${station.name} » n'a pas de flux sécurisé : le site ne peut pas la lire, l'app Android le peut`)
  if (station.hls && !hlsOk) return toast(`Ce navigateur ne sait pas lire le flux de « ${station.name} »`)
  if (currentStation()?.id === station.id) { if (!player.playing && !player.loading) toggle(); return }
  liveErrors = 0
  original = null
  player.shuffled = false
  player.radio = null
  player.station = station
  player.queue = [{ uid: ++uid, track: { id: station.id, title: station.name, artist: station.detail, duration: 0, cover: station.logo, key: station.id, likedAt: 0, offline: false, playedAt: 0, plays: 0 } }]
  load(0)
}

export function play(tracks: Track[], start = 0, options: { radio?: string | null; shuffle?: boolean } = {}) {
  if (tracks.length === 0) return
  let list = entries(tracks)
  original = options.shuffle ? list.map(e => e.uid) : null
  if (options.shuffle) list = shuffle(list)
  player.queue = list
  player.radio = options.radio ?? null
  player.shuffled = !!options.shuffle
  load(options.shuffle ? 0 : start)
}

/** Démarre tout de suite sur [track] ; la file se complète avec des titres similaires. */
export function startRadio(track: Track) {
  const name = `Radio · ${track.title}`
  if (currentTrack()?.id === track.id) {
    player.queue = player.queue.slice(0, player.index + 1)
    player.radio = name
    original = null
    player.shuffled = false
    if (el().paused) toggle()
    queueChanged()
  } else play([track], 0, { radio: name })
  toast(`Radio lancée à partir de « ${track.title} »`)
}

async function launchRadio(name: string, load: () => Promise<Track[]>) {
  if (player.radioLoading) return
  player.radioLoading = true
  try {
    const tracks = await load()
    if (tracks.length === 0) toast('Aucun titre trouvé pour cette radio')
    else play(tracks, 0, { radio: `Radio · ${name}` })
  } catch (e) {
    toast(e instanceof Error ? e.message : String(e))
  } finally {
    player.radioLoading = false
  }
}
export const radioForQuery = (query: string) => launchRadio(query, () => get<Track[]>(`/api/radio/query?q=${encodeURIComponent(query)}`))
export const radioForStyle = (name: string, seeds: string[]) => launchRadio(name, () => post<Track[]>('/api/radio/style', { seeds }))

export function playNext(tracks: Track[]) {
  if (player.queue.length === 0) return play(tracks)
  player.queue.splice(player.index + 1, 0, ...entries(tracks))
  queueChanged()
  toast('Sera lu juste après')
}

export function enqueue(tracks: Track[]) {
  if (player.queue.length === 0) return play(tracks)
  player.queue.push(...entries(tracks))
  queueChanged()
  toast('Ajouté à la file d\'attente')
}

export function toggle() {
  if (!currentTrack()) return
  stopFade()
  if (currentStation()) {
    // Une radio mise en pause reprend au direct, pas là où elle s'était arrêtée.
    if (live.getAttribute('src')) { stopLive(); player.playing = false; player.loading = false } else load(player.index)
    return
  }
  const a = el()
  if (!a.paused) return a.pause()
  if (app.settings.equalizer) applyEq()
  // File restaurée à l'ouverture, ou terminée : le titre n'est pas encore chargé.
  if (!a.getAttribute('src')) load(player.index, true, player.position)
  else if (a.ended) load(0)
  else start(a)
}

export function next() { const n = nextIndex(); if (n !== null) load(n) }
export function previous() { if (player.position > 3 || player.index === 0) seek(0); else load(player.index - 1) }
export function seek(seconds: number) {
  if (currentStation()) return
  stopFade()
  player.position = seconds
  if (el().getAttribute('src')) el().currentTime = seconds
}
export function jumpTo(index: number) { load(index) }

export function move(from: number, to: number) {
  if (from === to || to < 0 || to >= player.queue.length) return
  const [item] = player.queue.splice(from, 1)
  player.queue.splice(to, 0, item)
  if (from === player.index) player.index = to
  else if (from < player.index && to >= player.index) player.index--
  else if (from > player.index && to <= player.index) player.index++
  queueChanged()
}

export function removeAt(index: number) {
  if (index === player.index) {
    player.queue.splice(index, 1)
    if (player.queue[index]) load(index, player.playing)
    else { stop(); player.index = Math.max(0, player.queue.length - 1) }
  } else {
    player.queue.splice(index, 1)
    if (index < player.index) player.index--
    queueChanged()
  }
}

function stop() {
  stopFade()
  dropPreload()
  stopLive()
  el().pause()
  el().removeAttribute('src')
  player.playing = false
  player.loading = false
  save()
}

export function cycleRepeat() { player.repeat = ((player.repeat + 1) % 3) as 0 | 1 | 2 }

/** Mélange réellement les titres à venir : la file affichée est toujours l'ordre de lecture (et de préchargement). */
export function toggleShuffle() {
  const head = player.queue.slice(0, player.index + 1)
  const upcoming = player.queue.slice(player.index + 1)
  if (original === null) {
    original = player.queue.map(e => e.uid)
    player.queue = [...head, ...shuffle(upcoming)]
  } else {
    const rank = new Map(original.map((id, i) => [id, i]))
    original = null
    player.queue = [...head, ...upcoming.sort((a, b) => (rank.get(a.uid) ?? 1e9) - (rank.get(b.uid) ?? 1e9))]
  }
  player.shuffled = original !== null
  queueChanged()
}

/** Écarte un titre ou son artiste des radios, et le retire de ce qui va être joué. */
export async function block(track: Track, artist: boolean) {
  await attempt(() => post('/api/blocked', { track, artist }))
  const same = (t: Track) => (artist ? t.artist.toLowerCase() === track.artist.toLowerCase() : t.key === track.key)
  player.queue = player.queue.filter((e, i) => i <= player.index || !same(e.track))
  const now = currentTrack()
  if (now && same(now) && nextIndex() !== null) next()
  toast(`« ${artist ? track.artist : track.title} » ne sera plus proposé`)
  loadState()
}

export function setSleep(sleep: Sleep) {
  clearTimeout(sleepTimer)
  player.sleep = sleep
  if (sleep && sleep !== 'end') sleepTimer = window.setTimeout(() => { stopFade(); el().pause(); if (currentStation()) { stopLive(); player.playing = false; player.loading = false } player.sleep = null }, Math.max(0, sleep.at - Date.now()))
}

// --- File gardée d'une visite à l'autre ---
function save() {
  if (saveTimer) return
  saveTimer = window.setTimeout(() => {
    saveTimer = 0
    if (currentStation()) return
    try {
      // Une station restée dans la file ne se garde pas : son flux ne se retrouverait pas à la prochaine visite.
      const kept = player.queue.filter(e => !isStation(e.track.id))
      localStorage.setItem('queue', JSON.stringify({ tracks: kept.map(e => e.track), index: Math.max(0, kept.indexOf(player.queue[player.index])), position: player.position, radio: player.radio }))
    } catch { /* stockage plein : sans gravité */ }
  }, 1000)
}

export function restore() {
  try {
    const saved = JSON.parse(localStorage.getItem('queue') ?? 'null')
    if (!saved?.tracks?.length) return
    player.queue = entries(saved.tracks)
    player.index = Math.min(saved.index ?? 0, player.queue.length - 1)
    player.position = saved.position ?? 0
    player.duration = currentTrack()?.duration ?? 0
    player.radio = saved.radio ?? null
    setCurrent(currentTrack()?.id ?? null)
  } catch { /* file illisible : on repart de zéro */ }
}

if ('mediaSession' in navigator) {
  const ms = navigator.mediaSession
  ms.setActionHandler('play', toggle)
  ms.setActionHandler('pause', toggle)
  ms.setActionHandler('previoustrack', previous)
  ms.setActionHandler('nexttrack', next)
  ms.setActionHandler('seekto', e => { if (e.seekTime != null) seek(e.seekTime) })
}
