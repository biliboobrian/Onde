import { VERSION } from './changelog'

/**
 * Erreurs rencontrées sur cet appareil (lecture, réseau, autorisations, plantages…), envoyées au serveur pour que
 * l'administrateur les voie dans l'historique. Elles attendent dans le stockage local tant que le serveur est
 * injoignable, et une même erreur répétée ne fait qu'une ligne avec son compte.
 */
export type ErrorKind = 'connexion' | 'son' | 'bluetooth' | 'autorisation' | 'stockage' | 'synchro' | 'plantage' | 'autre'
interface Pending { at: number; kind: ErrorKind; message: string; detail: string; count: number }

const KEY = 'errors'
const MAX = 40
let timer = 0
let sending = false
/** Faux tant que personne n'est connecté : le serveur refuserait l'envoi. */
let enabled = false

function read(): Pending[] {
  try { const list = JSON.parse(localStorage.getItem(KEY) ?? '[]'); return Array.isArray(list) ? list : [] } catch { return [] }
}
function write(list: Pending[]) {
  try { if (list.length) localStorage.setItem(KEY, JSON.stringify(list.slice(-MAX))); else localStorage.removeItem(KEY) } catch { /* stockage plein */ }
}

const text = (value: unknown) => (value instanceof Error ? `${value.name}: ${value.message}` : String(value))

/** Note une erreur. [message] la nomme de façon stable (c'est lui qui regroupe) ; [detail] porte ce qui varie. */
export function report(kind: ErrorKind, message: string, detail: unknown = '') {
  try {
    const list = read()
    const entry: Pending = { at: Date.now(), kind, message: message.slice(0, 200), detail: text(detail).slice(0, 600), count: 1 }
    const same = list.find(e => e.kind === kind && e.message === entry.message)
    if (same) { same.at = entry.at; same.count = Math.min(1000, same.count + 1); if (entry.detail) same.detail = entry.detail }
    else list.push(entry)
    write(list)
    schedule(8000)
  } catch { /* signaler une erreur ne doit jamais en provoquer une autre */ }
}

function schedule(delay: number) {
  clearTimeout(timer)
  timer = window.setTimeout(flush, delay)
}

async function flush() {
  if (sending || !enabled || !navigator.onLine) return
  const list = read()
  if (list.length === 0) return
  sending = true
  try {
    const r = await fetch('/api/errors', {
      method: 'POST', credentials: 'same-origin', headers: { 'X-Onde': '1', 'Content-Type': 'application/json' },
      body: JSON.stringify({ client: 'web', version: VERSION, device: device(), errors: list.slice(0, 30) }),
    })
    // Refus du serveur (session fermée, version trop ancienne) : ces erreurs ne partiront pas davantage plus tard.
    if (r.ok || (r.status >= 400 && r.status < 500 && r.status !== 401)) {
      // Ce qui a été noté pendant l'envoi reste en attente.
      const sent = new Map(list.map(e => [e.kind + e.message, e.count]))
      write(read().map(e => ({ ...e, count: e.count - (sent.get(e.kind + e.message) ?? 0) })).filter(e => e.count > 0))
    }
  } catch { /* serveur injoignable : prochain essai au retour du réseau */ } finally {
    sending = false
  }
}

/** Navigateur et système, sans le détail des numéros de version. */
function device() {
  const ua = navigator.userAgent
  const browser = /Edg\//.test(ua) ? 'Edge' : /Firefox\//.test(ua) ? 'Firefox' : /Chrome\//.test(ua) ? 'Chrome' : /Safari\//.test(ua) ? 'Safari' : 'Navigateur'
  const version = ua.match(/(?:Edg|Firefox|Chrome|Version)\/(\d+)/)?.[1] ?? ''
  const system = /Android/.test(ua) ? 'Android' : /iPhone|iPad/.test(ua) ? 'iOS' : /Windows/.test(ua) ? 'Windows' : /Mac OS/.test(ua) ? 'macOS' : /Linux/.test(ua) ? 'Linux' : ''
  const installed = matchMedia('(display-mode: standalone), (display-mode: fullscreen)').matches ? 'app installée' : ''
  return [`${browser} ${version}`.trim(), system, installed].filter(Boolean).join(' · ')
}

/** À appeler une fois le compte connu : écoute les erreurs que rien n'a rattrapées et envoie ce qui attendait. */
export function watchErrors() {
  if (enabled) return
  enabled = true
  window.addEventListener('error', e => {
    // Une image ou un script qui ne charge pas passe aussi par ici, sans message : ce n'est pas un plantage.
    if (!e.message) return
    report('plantage', e.message, `${(e.filename ?? '').split('/').pop()}:${e.lineno} · ${location.hash || '#/'}`)
  })
  window.addEventListener('unhandledrejection', e => {
    const reason = e.reason
    if (reason?.name === 'AbortError') return
    report('plantage', text(reason).slice(0, 200), `Promesse rejetée · ${location.hash || '#/'}`)
  })
  window.addEventListener('online', () => schedule(3000))
  schedule(5000)
}
