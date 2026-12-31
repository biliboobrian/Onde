/**
 * Journal de lecture : ce que fait le lecteur, minute par minute, envoyé au serveur (qui l'écrit dans son propre
 * journal). Sert à comprendre ce qui se passe écran éteint, là où rien ne s'observe sur le téléphone. Les lignes
 * attendent sur l'appareil tant que le serveur est injoignable.
 */
let lines: string[] = []
try { lines = JSON.parse(localStorage.getItem('journal') ?? '[]') } catch { /* journal illisible : on repart de zéro */ }
let sending = false
let timer = 0

export function note(text: string) {
  const d = new Date()
  const at = `${d.toTimeString().slice(0, 8)}.${String(d.getMilliseconds()).padStart(3, '0')}`
  lines.push(`${at} ${document.hidden ? 'caché' : 'visible'} ${text}`)
  if (lines.length > 300) lines = lines.slice(-300)
  try { localStorage.setItem('journal', JSON.stringify(lines)) } catch { /* stockage plein */ }
  if (!timer) timer = window.setTimeout(flush, 2000)
}

async function flush() {
  timer = 0
  if (sending || lines.length === 0) return
  sending = true
  const sent = lines.length
  try {
    const r = await fetch('/api/journal', { method: 'POST', credentials: 'same-origin', keepalive: true, headers: { 'X-Onde': '1', 'Content-Type': 'application/json' }, body: JSON.stringify({ lines }) })
    if (r.ok) {
      lines = lines.slice(sent)
      localStorage.setItem('journal', JSON.stringify(lines))
    }
  } catch { /* pas de réseau : au prochain essai */ } finally {
    sending = false
  }
}

document.addEventListener('visibilitychange', () => { note('visibilité changée'); flush() })
document.addEventListener('freeze', () => note('page gelée'))
document.addEventListener('resume', () => note('page dégelée'))
// Une minuterie qui arrive en retard trahit une page ralentie ou suspendue par le téléphone.
let beat = Date.now()
setInterval(() => {
  const late = Date.now() - beat - 5000
  beat = Date.now()
  if (late > 3000) note(`minuterie en retard de ${Math.round(late / 1000)} s`)
}, 5000)
