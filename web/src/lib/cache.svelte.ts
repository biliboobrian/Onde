import { report } from './errors'
import { SvelteSet } from 'svelte/reactivity'
import { audioUrl } from './api'
import { app, device } from './store.svelte'

/**
 * Cache audio de cet appareil, sur le même principe que l'app Android : chaque titre est gardé en entier, avec
 * une date posée à sa mise en cache et repoussée à chaque écoute. Quand le cache est plein, les dates les plus
 * anciennes partent en premier ; les titres gardés hors-ligne restent. Le service worker sert ces fichiers au
 * lecteur, avec ou sans réseau.
 */
interface Entry { id: string; size: number; date: number }

const CACHE = 'onde-audio'
export const cached = new SvelteSet<string>()
export const usage = $state({ bytes: 0, pinnedBytes: 0, downloading: 0 })

const entries = new Map<string, Entry>()
const inflight = new Map<string, Promise<void>>()
/** Titre en cours de lecture : jamais évincé. */
let current: string | null = null
let dbPromise: Promise<IDBDatabase> | null = null

function db() {
  return (dbPromise ??= new Promise((resolve, reject) => {
    const open = indexedDB.open('onde', 1)
    open.onupgradeneeded = () => open.result.createObjectStore('audio', { keyPath: 'id' })
    open.onsuccess = () => resolve(open.result)
    open.onerror = () => reject(open.error)
  }))
}

async function store<T>(mode: IDBTransactionMode, action: (s: IDBObjectStore) => IDBRequest<T>): Promise<T> {
  const s = (await db()).transaction('audio', mode).objectStore('audio')
  return new Promise((resolve, reject) => { const r = action(s); r.onsuccess = () => resolve(r.result); r.onerror = () => reject(r.error) })
}

function count() {
  let bytes = 0, pinned = 0
  for (const e of entries.values()) { bytes += e.size; if (app.pinned.has(e.id)) pinned += e.size }
  usage.bytes = bytes
  usage.pinnedBytes = pinned
}

export const available = 'caches' in window && 'indexedDB' in window

/**
 * Autorisation de stockage du navigateur : `persisted` est vrai quand il s'engage à ne pas effacer ces données
 * de lui-même. Une page peut demander cette autorisation, jamais la rendre : elle se retire dans les réglages
 * du site, côté navigateur.
 */
export const permission = $state({ persisted: false })

async function readPermission() {
  try { permission.persisted = (await navigator.storage?.persisted?.()) ?? false } catch { /* API absente */ }
}

async function watchPermission() {
  await readPermission()
  try {
    const status = await navigator.permissions.query({ name: 'persistent-storage' })
    status.onchange = readPermission
  } catch { /* permission inconnue de ce navigateur */ }
}

/** Active ou coupe le stockage sur cet appareil. L'activer demande l'autorisation du navigateur. */
export async function setStorage(on: boolean) {
  device.storage = on
  localStorage.setItem('storage', on ? '1' : '0')
  if (!on) { wanted = []; return }
  try { permission.persisted = (await navigator.storage?.persist?.()) ?? false } catch { /* API absente */ }
  work()
}

export async function initCache() {
  if (!available) return
  watchPermission()
  try {
    const keys = new Set((await (await caches.open(CACHE)).keys()).map(r => new URL(r.url).searchParams.get('id')))
    for (const e of await store<Entry[]>('readonly', s => s.getAll())) if (keys.has(e.id)) { entries.set(e.id, e); cached.add(e.id) }
    count()
  } catch { /* navigation privée : pas de cache, le reste fonctionne */ }
}

async function download(id: string) {
  const r = await fetch(audioUrl(id), { credentials: 'same-origin' })
  if (!r.ok) throw new Error(`Téléchargement refusé (${r.status})`)
  const blob = await r.blob()
  const headers = { 'Content-Type': r.headers.get('Content-Type') ?? 'audio/mp4', 'Content-Length': String(blob.size) }
  await (await caches.open(CACHE)).put(audioUrl(id), new Response(blob, { headers }))
  const entry = { id, size: blob.size, date: Date.now() }
  await store('readwrite', s => s.put(entry))
  entries.set(id, entry)
  cached.add(id)
  count()
  await evict()
}

/** Met le titre en cache s'il n'y est pas. Deux demandes pour le même titre partagent le même téléchargement. */
export function fetchTrack(id: string): Promise<void> {
  if (!available || !device.storage || cached.has(id)) return Promise.resolve()
  let job = inflight.get(id)
  if (!job) {
    usage.downloading++
    job = download(id).finally(() => { inflight.delete(id); usage.downloading-- })
    inflight.set(id, job)
  }
  return job
}

/** Le titre vient d'être écouté : sa date de cache devient celle de maintenant. */
export function touch(id: string) {
  const e = entries.get(id)
  if (!e) return
  e.date = Date.now()
  store('readwrite', s => s.put({ ...e })).catch(() => {})
}

export function setCurrent(id: string | null) { current = id }

async function remove(id: string) {
  await (await caches.open(CACHE)).delete(audioUrl(id))
  await store('readwrite', s => s.delete(id))
  entries.delete(id)
  cached.delete(id)
}

async function evict() {
  const limit = device.cacheLimitMb * 1024 * 1024
  const free = [...entries.values()].filter(e => !app.pinned.has(e.id)).sort((a, b) => a.date - b.date)
  let total = free.reduce((sum, e) => sum + e.size, 0)
  for (const e of free) {
    if (total <= limit) break
    if (e.id === current) continue
    await remove(e.id)
    total -= e.size
  }
  count()
}

/** Vide le cache automatique ; les titres gardés hors-ligne restent. */
export async function clearCache() {
  for (const e of [...entries.values()]) if (!app.pinned.has(e.id) && e.id !== current) await remove(e.id)
  count()
}

let wanted: string[] = []
let working = false

/** Titres à venir dans la file : téléchargés l'un après l'autre, les plus proches d'abord. */
export function prefetch(ids: string[]) {
  wanted = ids.filter(id => !cached.has(id))
  work()
}

async function work() {
  if (working || !available || !device.storage) return
  working = true
  try {
    while (app.online && device.storage) {
      // La file d'attente passe avant les titres gardés hors-ligne.
      const id = wanted.find(i => !cached.has(i)) ?? [...app.pinned].find(i => !cached.has(i) && !failed.has(i))
      if (!id) break
      try { await fetchTrack(id) } catch (e) {
        failed.add(id)
        wanted = wanted.filter(i => i !== id)
        const full = (e as Error)?.name === 'QuotaExceededError'
        if (full || app.online) report(full ? 'stockage' : 'connexion', full ? 'Stockage plein : titre non gardé sur l\'appareil' : 'Mise en cache d\'un titre échouée', `${id} · ${e instanceof Error ? e.message : e}`)
      }
    }
  } finally {
    working = false
  }
}

/** Titres refusés par leur fournisseur : pas de nouvel essai avant le prochain chargement de la page. */
const failed = new Set<string>()

/** À appeler quand la liste des titres gardés hors-ligne change. */
export function syncPinned() {
  count()
  if (app.pinned.size > 0 && device.storage) navigator.storage?.persist?.().then(ok => { permission.persisted = ok }).catch(() => {})
  work()
}
