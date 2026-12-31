/**
 * Nouveautés d'Onde web, la version la plus récente en premier. La première entrée donne le numéro de version
 * affiché dans les réglages : elle doit porter celui de l'étiquette `web-vX.Y.Z` qui publie le site.
 */
export const CHANGELOG: { version: string; changes: string[] }[] = [
  { version: '1.0.16', changes: ['Le journal de lecture, qui a servi à trouver la panne d\'enchaînement, est retiré'] },
  { version: '1.0.15', changes: ['Écran éteint ou app en arrière-plan : le fondu vers le titre suivant n\'est plus coupé par le navigateur, et s\'il l\'est quand même le titre suivant s\'enchaîne sans fondu'] },
  { version: '1.0.14', changes: ['Le journal de lecture arrive bien au serveur'] },
  { version: '1.0.13', changes: [
    'Journal de lecture envoyé au serveur, pour comprendre pourquoi les titres ne s\'enchaînent pas écran éteint',
  ] },
  { version: '1.0.12', changes: [
    'Écran éteint, le titre suivant s\'enchaîne : il se charge avant la fin du titre en cours au lieu d\'attendre le retour dans l\'app',
  ] },
  { version: '1.0.11', changes: [
    'Application installée sur Android : le bouton retour demande confirmation avant de quitter, au lieu de couper la musique',
    'Tirer l\'écran vers le bas ne recharge plus la page',
    'Réglages : numéro de version et liste des nouveautés, rappelées après chaque mise à jour',
  ] },
  { version: '1.0.10', changes: [
    'Les barres du système prennent les couleurs du thème',
    'Mode voiture en plein écran',
    'Les titres longs ne sont plus préchargés',
  ] },
  { version: '1.0.9', changes: ['Recherche : onglet « Titres longs »'] },
  { version: '1.0.8', changes: ['Mode voiture repensé en paysage', 'hearthis.at ne propose plus les sets de DJ'] },
  { version: '1.0.7', changes: ['Albums dans la recherche', 'Téléchargements plus tenaces quand le réseau flanche'] },
  { version: '1.0.6', changes: ['hearthis.at rejoint les fournisseurs, tous activés par défaut'] },
  { version: '1.0.5', changes: ['Serveur : dossier de musique configurable'] },
  { version: '1.0.4', changes: ['Suppression d\'une invitation', 'Pastilles d\'état sur les titres'] },
  { version: '1.0.3', changes: ['Invitations : pastille d\'état sur une ligne'] },
  { version: '1.0.2', changes: ['Bouton d\'installation', 'Tableau des invitations avec copie du lien'] },
  { version: '1.0.1', changes: ['Onglets d\'administration', 'Réglage du stockage de l\'appareil'] },
]

export const VERSION = CHANGELOG[0].version

/** Les versions sorties depuis `since` ; toutes si elle est inconnue ou absente. */
export function changesSince(since?: string) {
  const i = CHANGELOG.findIndex(c => c.version === since)
  return i < 0 ? CHANGELOG : CHANGELOG.slice(0, i)
}

/** La version vue à la dernière ouverture si elle a changé depuis, puis retient la version actuelle. */
export function updatedFrom(): string | null {
  // Avant la 1.0.11 rien n'était retenu : une file de lecture enregistrée trahit une installation plus ancienne.
  const seen = localStorage.getItem('version') ?? (localStorage.getItem('queue') ? '1.0.10' : VERSION)
  localStorage.setItem('version', VERSION)
  localStorage.removeItem('journal') // reste du journal de lecture des versions 1.0.13 à 1.0.15
  return seen === VERSION ? null : seen
}
