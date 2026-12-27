const SR = (window as any).SpeechRecognition ?? (window as any).webkitSpeechRecognition
/** La dictée dépend du navigateur : Chrome, Edge et Safari la proposent, pas Firefox. */
export const voiceAvailable = !!SR

export function listen(): Promise<string> {
  return new Promise((resolve, reject) => {
    const r = new SR()
    let done = false
    r.lang = 'fr-FR'
    r.maxAlternatives = 1
    r.onresult = (e: any) => { done = true; resolve(e.results[0][0].transcript) }
    r.onerror = (e: any) => { done = true; reject(new Error(e.error === 'not-allowed' ? 'Le micro est refusé pour ce site' : 'Je n\'ai rien entendu')) }
    r.onend = () => { if (!done) reject(new Error('Je n\'ai rien entendu')) }
    r.start()
  })
}
