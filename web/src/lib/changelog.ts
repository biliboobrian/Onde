/**
 * Nouveautés d'Onde web, la version la plus récente en premier. La première entrée donne le numéro de version
 * affiché dans les réglages : elle doit porter celui de l'étiquette `web-vX.Y.Z` qui publie le site.
 *
 * Deux sortes de textes : `changes` pour tout le monde, `admin` pour ce qui ne concerne que l'administration
 * (serveur, comptes, diagnostic), montré aux seuls administrateurs. Une version peut n'avoir que l'un des deux.
 */
export interface Release { version: string; changes?: string[]; admin?: string[] }
export const CHANGELOG: Release[] = [
  { version: '1.0.27',
    changes: ['Radios en direct : le titre que la station annonce diffuser s\'affiche dans le lecteur, le mini-lecteur, le mode voiture et sur l\'écran verrouillé, quand la station le donne'] },
  { version: '1.0.26',
    changes: ['Radios en direct : tous les pays de l\'annuaire sont proposés (235 au lieu de 88), dont la Syrie, l\'Irak, la Jordanie, le Koweït ou le Qatar',
      'Le choix du pays devient un champ de recherche : tape quelques lettres, avec ou sans accents, et choisis dans la liste'] },
  { version: '1.0.25',
    changes: ['Sur ordinateur, les rangées horizontales (écoutés récemment, albums, onglets) se font défiler en les tirant à la souris, comme au doigt'] },
  { version: '1.0.24',
    changes: ['Sur ordinateur, le lecteur a un réglage du volume, avec un bouton pour couper le son ; il est retenu par appareil et vaut aussi pour les radios en direct',
      'Application installée : elle s\'ouvre en plein écran sur tous les écrans, plus seulement en mode voiture (il peut falloir la réinstaller pour que le téléphone prenne le changement)'] },
  { version: '1.0.23',
    changes: ['Sur ordinateur, les barres de défilement prennent la teinte de la lecture en cours, sur le fond de l\'écran',
      'Le site et l\'app Android signalent à l\'administrateur les erreurs qu\'ils rencontrent (lecture, réseau, autorisations, plantages)'],
    admin: ['Historique : nouvel écran « Erreurs des appareils », une ligne par erreur avec son nombre d\'occurrences, le compte, l\'appareil et la version, filtrable par sorte (connexion, son, Bluetooth, autorisation, stockage, synchronisation, plantage)'] },
  { version: '1.0.22',
    changes: ['Sur ordinateur, les listes déroulantes (pays des radios, tri, réglages) prennent les couleurs du thème et de la lecture en cours'] },
  { version: '1.0.21',
    changes: ['Radios en direct : depuis l\'accueil, cherche une station dans un annuaire mondial ou parcours les plus écoutées d\'un pays, écoute-la en continu et garde tes préférées',
      'Tes stations sont communes au site et à l\'app Android, et se retrouvent dans le mode voiture, sous « Radios »',
      'Le site ne propose que les stations que le navigateur peut lire ; l\'égaliseur ne s\'applique pas aux radios en direct'] },
  { version: '1.0.20',
    changes: ['« Garder hors-ligne » ne suit plus l\'app Android : ce que tu gardes dans l\'app reste dans l\'app, ce que tu gardes ici reste sur le site'] },
  { version: '1.0.19',
    changes: ['L\'app Android peut se relier à ton compte : favoris, playlists, écoutes et réglages deviennent communs avec le site',
      'Sur Android, une icône à côté du mode voiture ouvre l\'application native, ou la télécharge si elle n\'est pas installée',
      'Micro bloqué : les étapes indiquées passent par Chrome, qui détient l\'autorisation pour l\'app installée'],
    admin: ['Historique : les titres que l\'app Android télécharge elle-même y sont notés, sans passer par le cache du serveur',
      'Disque : la taille du cache audio du serveur se règle depuis l\'onglet, sans relancer le serveur'] },
  { version: '1.0.18',
    changes: ['Dictée : si le micro est bloqué, une fenêtre explique comment l\'autoriser et permet de réessayer aussitôt'] },
  { version: '1.0.17',
    changes: ['Le bouton retour referme la file d\'attente, un menu ou une fenêtre ouverte, au lieu de changer d\'écran'],
    admin: [
      'Utilisateurs : trois onglets (comptes, invitations, invitations terminées), en lignes compactes et par pages',
      'Comptes : date de la dernière visite, et bouton pour promouvoir un membre administrateur ou le rétrograder',
      'Les nouveautés distinguent ce qui concerne tout le monde de ce qui ne concerne que l\'administration',
    ] },
  { version: '1.0.16', admin: ['Le journal de lecture, qui a servi à trouver la panne d\'enchaînement, est retiré'] },
  { version: '1.0.15', changes: ['Écran éteint ou app en arrière-plan : le fondu vers le titre suivant n\'est plus coupé par le navigateur, et s\'il l\'est quand même le titre suivant s\'enchaîne sans fondu'] },
  { version: '1.0.14', admin: ['Le journal de lecture arrive bien au serveur'] },
  { version: '1.0.13', admin: [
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
  { version: '1.0.5', admin: ['Serveur : dossier de musique configurable (MUSIC_DIR)'] },
  { version: '1.0.4', changes: ['Suppression d\'une invitation', 'Pastilles d\'état sur les titres'] },
  { version: '1.0.3', changes: ['Invitations : pastille d\'état sur une ligne'] },
  { version: '1.0.2', changes: ['Bouton d\'installation', 'Tableau des invitations avec copie du lien'] },
  { version: '1.0.1', changes: ['Réglage du stockage de l\'appareil'], admin: ['Onglets d\'administration dans les réglages'] },
]

export const VERSION = CHANGELOG[0].version

/**
 * Les versions sorties depuis `since` (toutes si elle est inconnue ou absente), avec ce que ce compte peut en
 * lire : les versions qui n'ont rien pour lui n'apparaissent pas.
 */
export function changesSince(since: string | undefined, admin: boolean) {
  const i = CHANGELOG.findIndex(c => c.version === since)
  return (i < 0 ? CHANGELOG : CHANGELOG.slice(0, i))
    .map(c => ({ version: c.version, changes: c.changes ?? [], admin: admin ? c.admin ?? [] : [] }))
    .filter(c => c.changes.length + c.admin.length > 0)
}

/** La version vue à la dernière ouverture si elle a changé depuis, puis retient la version actuelle. */
export function updatedFrom(): string | null {
  // Avant la 1.0.11 rien n'était retenu : une file de lecture enregistrée trahit une installation plus ancienne.
  const seen = localStorage.getItem('version') ?? (localStorage.getItem('queue') ? '1.0.10' : VERSION)
  localStorage.setItem('version', VERSION)
  localStorage.removeItem('journal') // reste du journal de lecture des versions 1.0.13 à 1.0.15
  return seen === VERSION ? null : seen
}
