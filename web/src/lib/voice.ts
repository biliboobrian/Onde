const SR = (window as any).SpeechRecognition ?? (window as any).webkitSpeechRecognition
/** La dictée dépend du navigateur : Chrome, Edge et Safari la proposent, pas Firefox. */
export const voiceAvailable = !!SR

const REFUSED = 'Le micro est bloqué pour ce site : autorisez-le dans les réglages du navigateur'

/** Vérifie le droit d'utiliser le micro et fait apparaître la demande du navigateur s'il n'a pas encore été accordé. */
async function allowMicrophone() {
  const state = await navigator.permissions?.query({ name: 'microphone' as PermissionName }).then(p => p.state, () => null) ?? null
  if (state === 'granted') return
  if (state === 'denied') throw new Error(REFUSED)
  // Pas encore décidé, ou navigateur qui ne sait pas le dire : ouvrir le micro déclenche la demande.
  if (!navigator.mediaDevices?.getUserMedia) return
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true })
    stream.getTracks().forEach(t => t.stop())
  } catch (e) {
    const name = (e as DOMException)?.name
    if (name === 'NotAllowedError' || name === 'SecurityError') throw new Error(REFUSED)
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
    r.onerror = (e: any) => { done = true; reject(new Error(e.error === 'not-allowed' ? REFUSED : 'Je n\'ai rien entendu')) }
    r.onend = () => { if (!done) reject(new Error('Je n\'ai rien entendu')) }
    r.start()
  })
}
