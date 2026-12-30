import { toast } from './store.svelte'

/**
 * Installation du site comme application. Chrome, Edge et les navigateurs Android annoncent qu'elle est possible
 * par « beforeinstallprompt », à garder pour l'ouvrir au clic. Safari sur iPhone n'annonce rien : l'ajout se fait
 * par son menu Partager, d'où un simple mode d'emploi.
 */
interface InstallPrompt extends Event { prompt(): Promise<void>; userChoice: Promise<{ outcome: 'accepted' | 'dismissed' }> }

let prompt: InstallPrompt | null = null
/** Le site tourne comme une application installée, sans la barre du navigateur. */
export const standalone = matchMedia('(display-mode: standalone)').matches || matchMedia('(display-mode: fullscreen)').matches || (navigator as any).standalone === true
// Les iPad récents se présentent comme des Mac : l'écran tactile les distingue.
const ios = /iphone|ipad|ipod/i.test(navigator.userAgent) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1)

/** `available` : le bouton d'installation a quelque chose à proposer sur ce navigateur. */
export const install = $state({ available: ios && !standalone })

addEventListener('beforeinstallprompt', e => {
  e.preventDefault() // pas de bandeau du navigateur : c'est le bouton qui propose
  prompt = e as InstallPrompt
  install.available = true
})
addEventListener('appinstalled', () => { prompt = null; install.available = false })

export async function installApp() {
  if (!prompt) {
    if (ios) toast('Pour installer Onde : bouton Partager de Safari, puis « Sur l\'écran d\'accueil »')
    return
  }
  const asked = prompt
  prompt = null // une demande ne sert qu'une fois ; le navigateur en renvoie une si elle est refusée
  install.available = false
  await asked.prompt()
  if ((await asked.userChoice).outcome === 'accepted') toast('Onde est installée')
}
