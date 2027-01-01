import { report } from './errors'
import { standalone } from './install.svelte'
import { ui } from './nav.svelte'
import { toast } from './store.svelte'

const SR = (window as any).SpeechRecognition ?? (window as any).webkitSpeechRecognition
/** La dictée dépend du navigateur : Chrome, Edge et Safari la proposent, pas Firefox. */
export const voiceAvailable = !!SR

/** Le micro est refusé pour ce site : le navigateur ne reposera plus la question, il faut passer par ses réglages. */
export class MicBlocked extends Error {
  constructor() { super('Le micro est bloqué pour Onde') }
}

const permission = () => navigator.permissions?.query({ name: 'microphone' as PermissionName }).catch(() => null) ?? Promise.resolve(null)

/** Le chemin vers le réglage du micro, qui dépend de l'appareil et de la façon dont Onde est ouverte. */
export function micHelp(): string[] {
  const agent = navigator.userAgent
  if (/android/i.test(agent)) return standalone
    // L'app installée n'a aucune autorisation à elle : c'est Chrome qui détient le micro et le prête au site.
    ? ['Dans les paramètres Android : Applis › Chrome › Autorisations › Micro › Autoriser.',
      'Dans Chrome : ⋮ › Paramètres › Paramètres des sites › Micro. Active le micro, et si Onde figure dans « Bloqué », touche-le pour l\'autoriser.',
      'Reviens ici et appuie sur « Réessayer ».']
    : ['Touche l\'icône à gauche de l\'adresse, puis « Autorisations ».', 'Active « Micro ».', 'Reviens ici et appuie sur « Réessayer ».']
  if (/iphone|ipad/i.test(agent)) return ['Ouvre Réglages › Apps › Safari › Micro.', 'Choisis « Autoriser » ou « Demander ».', 'Reviens ici et appuie sur « Réessayer ».']
  return ['Clique sur l\'icône à gauche de l\'adresse.', 'Passe « Micro » sur « Autoriser ».', 'Appuie sur « Réessayer ».']
}

/** Vérifie le droit d'utiliser le micro et fait apparaître la demande du navigateur s'il n'a pas encore été accordé. */
async function allowMicrophone() {
  const state = (await permission())?.state ?? null
  if (state === 'granted') return
  if (state === 'denied') throw new MicBlocked()
  // Pas encore décidé, ou navigateur qui ne sait pas le dire : ouvrir le micro déclenche la demande.
  if (!navigator.mediaDevices?.getUserMedia) return
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true })
    stream.getTracks().forEach(t => t.stop())
  } catch (e) {
    const name = (e as DOMException)?.name
    if (name === 'NotAllowedError' || name === 'SecurityError') throw new MicBlocked()
    if (name === 'NotFoundError') throw new Error('Aucun micro détecté')
    // Autre échec (micro occupé…) : on laisse la dictée essayer et donner sa propre erreur.
  }
}

export async function listen(): Promise<string> {
  await allowMicrophone()
  return new Promise((resolve, reject) => {
    const r = new SR()
    let done = false
    r.lang = 'fr-FR'
    r.maxAlternatives = 1
    r.onresult = (e: any) => { done = true; resolve(e.results[0][0].transcript) }
    r.onerror = (e: any) => { done = true; reject(e.error === 'not-allowed' ? new MicBlocked() : new Error('Je n\'ai rien entendu')) }
    r.onend = () => { if (!done) reject(new Error('Je n\'ai rien entendu')) }
    r.start()
  })
}

let watched = false
/** Le panneau d'aide se referme de lui-même dès que le micro est autorisé dans les réglages. */
async function watchPermission() {
  if (watched) return
  const status = await permission()
  if (!status) return
  watched = true
  status.addEventListener('change', () => {
    if (status.state === 'granted' && ui.sheet?.kind === 'mic') { ui.sheet = null; toast('Micro autorisé : tu peux dicter') }
  })
}

/** Dictée prête à l'emploi : un micro bloqué ouvre le panneau qui explique comment l'autoriser. */
export async function dictate(): Promise<string | undefined> {
  try { return await listen() } catch (e) {
    if (e instanceof MicBlocked) { report('autorisation', 'Micro bloqué pour la dictée'); ui.sheet = { kind: 'mic' }; watchPermission() }
    else if ((e as Error)?.message === 'Aucun micro détecté') { report('son', 'Aucun micro détecté'); toast('Aucun micro détecté') }
    else toast(e instanceof Error ? e.message : String(e))
    return undefined
  }
}

/** Bouton « Réessayer » du panneau : redemande le micro, ce qui fait réapparaître la question si le réglage le permet. */
export async function retryMicrophone() {
  try { await allowMicrophone(); ui.sheet = null; toast('Micro autorisé : tu peux dicter') }
  catch (e) { toast(e instanceof MicBlocked ? 'Le micro est toujours bloqué' : e instanceof Error ? e.message : String(e)) }
}
