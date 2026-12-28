<script lang="ts">
  import { del, get, post } from '../lib/api'
  import { available, clearCache, permission, setStorage, usage } from '../lib/cache.svelte'
  import { ui } from '../lib/nav.svelte'
  import { app, attempt, changed, device, loadState, logout, saveSetting, setDevice, toast, unblock } from '../lib/store.svelte'
  import Icon from '../ui/Icon.svelte'
  import Switch from '../ui/Switch.svelte'
  import Admin from './Admin.svelte'

  /** Onglets visibles de l'administrateur seulement ; les autres comptes n'ont que leurs réglages. */
  const tabs = [['reglages', 'Réglages'], ['utilisateurs', 'Utilisateurs'], ['historique', 'Historique'], ['disque', 'Disque']] as const
  let tab = $state<(typeof tabs)[number][0]>('reglages')

  const s = $derived(app.settings)
  const size = (bytes: number) => (bytes >= 1024 ** 3 ? `${(bytes / 1024 ** 3).toFixed(1)} Go` : `${Math.round(bytes / 1024 ** 2)} Mo`)
  const day = (ms: number) => new Date(ms).toLocaleDateString('fr-FR', { day: 'numeric', month: 'short' })
  const providers = [['youtube', 'YouTube Music'], ['soundcloud', 'SoundCloud'], ['audiomack', 'Audiomack'], ['bandcamp', 'Bandcamp']] as const

  // --- Stockage ---
  const storageDetail = $derived(!device.storage ? 'Rien de nouveau ne s\'enregistre sur cet appareil'
    : permission.persisted ? 'Autorisé par le navigateur : il ne supprimera pas ces titres de lui-même'
    : 'Le navigateur n\'a pas accordé le stockage persistant : il peut effacer ces titres s\'il manque de place')
  async function toggleStorage(on: boolean) {
    await setStorage(on)
    if (on && !permission.persisted) toast('Stockage activé, mais le navigateur n\'a pas accordé l\'autorisation persistante')
  }

  // --- Compte ---
  let invites = $state<{ created: number; expires: number; usedBy: string | null; admin: boolean }[]>([])
  let inviteLink = $state('')
  let oldPassword = $state('')
  let newPassword = $state('')
  let changing = $state(false)
  const loadInvites = () => get<typeof invites>('/api/invites').then(l => { invites = l }).catch(() => {})
  loadInvites()
  async function invite() {
    const r = await attempt(() => post<{ token: string }>('/api/invites'))
    if (!r) return
    inviteLink = `${location.origin}/#/inscription/${r.token}`
    try { await navigator.clipboard.writeText(inviteLink); toast('Lien d\'invitation copié') } catch { /* le lien reste affiché */ }
    loadInvites()
  }
  async function changePassword(e: Event) {
    e.preventDefault()
    if (await attempt(() => post('/api/auth/password', { old: oldPassword, new: newPassword }))) {
      toast('Mot de passe changé')
      oldPassword = newPassword = ''
      changing = false
    }
  }

  // --- Sauvegarde ---
  async function exportBackup() {
    const data = await attempt(() => get<object>('/api/backup'))
    if (!data) return
    const a = document.createElement('a')
    a.href = URL.createObjectURL(new Blob([JSON.stringify(data)], { type: 'application/json' }))
    a.download = `onde-${new Date().toISOString().slice(0, 10)}.json`
    a.click()
    URL.revokeObjectURL(a.href)
  }
  async function importBackup(file: File | undefined) {
    if (!file) return
    const r = await attempt(async () => post<{ playlists: number; liked: number }>('/api/backup', await file.text()))
    if (r) { toast(`Sauvegarde restaurée : ${r.playlists} playlists, ${r.liked} favoris`); changed() }
  }
  const clearHistory = () => { ui.sheet = { kind: 'confirm', title: 'Effacer l\'historique ?', text: 'Les écoutes récentes et les compteurs d\'écoute seront remis à zéro. Favoris et playlists ne changent pas.', action: 'Effacer',
    done: async () => { await attempt(() => del('/api/history')); changed() } } }
</script>

<div class="screen">
  <div class="title-bar">
    <button class="icon-btn" aria-label="Retour" onclick={() => history.back()}><Icon name="back" /></button>
    <h1>Réglages</h1>
  </div>
  {#if app.user?.admin}
    <div class="pills">
      {#each tabs as [id, label]}
        <button class="pill-tab" class:on={tab === id} onclick={() => { tab = id }}>{label}</button>
      {/each}
    </div>
  {/if}

  {#if tab !== 'reglages' && app.user?.admin}
    <Admin {tab} />
  {:else}

  <div class="label">Compte</div>
  <div class="setting"><Icon name="person" /><span class="grow">{app.user?.name}{app.user?.admin ? ' · administrateur' : ''}</span>
    <button class="btn text" onclick={logout}>Se déconnecter</button></div>
  {#if changing}
    <form class="pad" style="display: flex; flex-direction: column; gap: 8px; padding-block: 8px" onsubmit={changePassword}>
      <input class="field" type="password" placeholder="Mot de passe actuel" autocomplete="current-password" bind:value={oldPassword} required />
      <input class="field" type="password" placeholder="Nouveau mot de passe (8 caractères au moins)" autocomplete="new-password" minlength="8" bind:value={newPassword} required />
      <div class="row" style="justify-content: flex-end"><button type="button" class="btn text" onclick={() => { changing = false }}>Annuler</button><button class="btn">Changer</button></div>
    </form>
  {:else}
    <button class="item" onclick={() => { changing = true }}><Icon name="edit" /><span class="grow">Changer de mot de passe</span></button>
  {/if}
  <button class="item" onclick={invite}><Icon name="link" /><span class="grow">Inviter quelqu'un<span class="muted small" style="display: block">Crée un lien d'inscription à usage unique, valable 30 jours</span></span></button>
  {#if inviteLink}<p class="pad small" style="word-break: break-all; color: var(--primary); user-select: all">{inviteLink}</p>{/if}
  {#each invites as i}
    <p class="pad muted small">Invitation{i.admin ? ' administrateur' : ''} du {day(i.created)} · {i.usedBy ? `utilisée par ${i.usedBy}` : i.expires < Date.now() ? 'expirée' : `valable jusqu'au ${day(i.expires)}`}</p>
  {/each}

  <div class="label">Fournisseurs</div>
  {#each providers as [key, label]}
    <Switch {label} checked={s[key]} onchange={v => saveSetting(key, v)} />
  {/each}

  <div class="label">Lecture</div>
  <Switch label="Lecture automatique" detail="Quand la file se termine, elle continue avec des titres similaires" checked={s.autoplay} onchange={v => saveSetting('autoplay', v)} />
  <Switch label="Fondu enchaîné" detail="Les titres s'enchaînent sans silence" checked={s.crossfade} onchange={v => saveSetting('crossfade', v)} />
  <Switch label="Volume homogène" detail="Ramène tous les titres au même niveau sonore" checked={s.evenVolume} onchange={v => saveSetting('evenVolume', v)} />
  <button class="item" onclick={() => { ui.sheet = { kind: 'eq' } }}><Icon name="eq" /><span class="grow">Égaliseur<span class="muted small" style="display: block">{s.equalizer ? 'Activé' : 'Désactivé'}</span></span></button>
  <Switch label="Mix du jour" detail="Une playlist renouvelée chaque nuit d'après tes écoutes" checked={s.dailyMix} onchange={v => saveSetting('dailyMix', v)} />

  <div class="label">Hors-ligne et cache de cet appareil</div>
  {#if !available}
    <p class="pad muted small">Ce navigateur ne permet pas de garder des titres (navigation privée ?) : la lecture passe toujours par le serveur.</p>
  {:else}
    <Switch label="Garder les favoris hors-ligne" detail="Chaque favori se télécharge sur tes appareils" checked={s.keepLikedOffline} onchange={v => saveSetting('keepLikedOffline', v)} />
    <Switch label="Sans réseau, passer aux titres disponibles" detail="La lecture saute ce qui n'est pas sur l'appareil au lieu de s'arrêter" checked={s.offlineFallback} onchange={v => saveSetting('offlineFallback', v)} />
    <Switch label="Stockage sur cet appareil" detail={storageDetail} checked={device.storage} onchange={toggleStorage} />
    <label class="setting" class:off={!device.storage}><span class="grow">Taille du cache<span class="muted small" style="display: block">Quand il est plein, les titres écoutés il y a le plus longtemps partent en premier</span></span>
      <select class="field" disabled={!device.storage} value={device.cacheLimitMb} onchange={e => setDevice('cacheLimitMb', Number(e.currentTarget.value))}>
        {#each [256, 512, 1024, 2048, 4096, 8192] as mb}<option value={mb}>{size(mb * 1024 ** 2)}</option>{/each}
      </select></label>
    <label class="setting" class:off={!device.storage}><span class="grow">Titres préchargés<span class="muted small" style="display: block">Nombre de titres à venir téléchargés d'avance</span></span>
      <select class="field" disabled={!device.storage} value={device.prefetchCount} onchange={e => setDevice('prefetchCount', Number(e.currentTarget.value))}>
        {#each [0, 2, 5, 10, 20] as n}<option value={n}>{n}</option>{/each}
      </select></label>
    <div class="setting"><span class="grow">{size(usage.bytes)} sur cet appareil<span class="muted small" style="display: block">dont {size(usage.pinnedBytes)} gardés hors-ligne{usage.downloading ? ' · téléchargement en cours' : ''}</span></span>
      <button class="btn text" onclick={async () => { await clearCache(); toast('Cache vidé : les titres hors-ligne sont restés') }}>Vider</button></div>
  {/if}

  <div class="label">Apparence</div>
  <label class="setting"><span class="grow">Thème</span>
    <select class="field" value={s.theme} onchange={e => saveSetting('theme', e.currentTarget.value as typeof s.theme)}>
      <option value="system">Comme le système</option><option value="dark">Sombre</option><option value="light">Clair</option>
    </select></label>
  <Switch label="Noir profond" detail="Fond entièrement noir avec le thème sombre" checked={s.amoled} onchange={v => saveSetting('amoled', v)} />
  <Switch label="Couleurs de la pochette" detail="L'interface prend la teinte du titre en cours" checked={s.coverColors} onchange={v => saveSetting('coverColors', v)} />

  <div class="label">Titres et artistes écartés des radios</div>
  {#each app.blocked as b (b.key)}
    <div class="setting"><span class="grow ellipsis">{b.label}</span><button class="btn text" onclick={() => unblock(b.key)}>Rétablir</button></div>
  {:else}
    <p class="pad muted small">Aucun. « Ne plus proposer », dans le menu d'un titre, l'ajoute ici.</p>
  {/each}

  <div class="label">Données</div>
  <button class="item" onclick={exportBackup}><Icon name="download" /><span class="grow">Exporter une sauvegarde<span class="muted small" style="display: block">Favoris, playlists et titres écartés, au même format que l'app Android</span></span></button>
  <label class="item" style="cursor: pointer"><Icon name="share" /><span class="grow">Restaurer une sauvegarde<span class="muted small" style="display: block">Ajoute son contenu à ta bibliothèque</span></span>
    <input type="file" accept=".json,application/json" hidden onchange={e => importBackup(e.currentTarget.files?.[0])} /></label>
  <button class="item" onclick={() => { ui.sheet = { kind: 'import' } }}><Icon name="link" /><span class="grow">Importer une playlist (lien ou CSV)</span></button>
  <button class="item" onclick={clearHistory}><Icon name="trash" /><span class="grow">Effacer l'historique d'écoute</span></button>

  <p class="pad muted small" style="padding-block: 24px; text-align: center">Onde web</p>
  {/if}
</div>
