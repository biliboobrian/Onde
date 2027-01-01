<script lang="ts">
  import { del, get, patch, put, type User } from '../lib/api'
  import { ui } from '../lib/nav.svelte'
  import { app, attempt, toast } from '../lib/store.svelte'
  import Icon from '../ui/Icon.svelte'
  import Invites from '../ui/Invites.svelte'
  import Pager from '../ui/Pager.svelte'

  /** Onglets des réglages réservés à l'administrateur. */
  let { tab }: { tab: 'utilisateurs' | 'historique' | 'disque' } = $props()

  const size = (bytes: number) => (bytes >= 1024 ** 3 ? `${(bytes / 1024 ** 3).toFixed(1)} Go` : `${Math.round(bytes / 1024 ** 2)} Mo`)
  const day = (ms: number) => new Date(ms).toLocaleDateString('fr-FR', { day: 'numeric', month: 'short' })
  const moment = (ms: number) => new Date(ms).toLocaleString('fr-FR', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' })

  // --- Utilisateurs ---
  type Account = User & { created: number; seen: number }
  const sections = [['comptes', 'Comptes'], ['invitations', 'Invitations'], ['terminees', 'Invitations terminées']] as const
  let section = $state<(typeof sections)[number][0]>('comptes')
  const PAGE = 10
  let page = $state(0)
  let users = $state<Account[] | null>(null)
  const setAdmin = (u: Account, admin: boolean) => { ui.sheet = { kind: 'confirm', action: admin ? 'Promouvoir' : 'Rétrograder',
    title: admin ? `Faire de ${u.name} un administrateur ?` : `Retirer les droits d'administrateur à ${u.name} ?`,
    text: admin ? 'Ce compte aura tous les droits sur ce serveur : comptes, invitations, historique et disque.' : 'Ce compte redevient un membre ordinaire. Sa bibliothèque ne change pas.',
    done: async () => { await attempt(() => patch(`/api/admin/users/${u.id}`, { admin })); loadUsers() } } }
  const loadUsers = () => get<NonNullable<typeof users>>('/api/admin/users').then(l => { users = l }).catch(e => { toast(e.message); users ??= [] })
  const removeUser = (u: User) => { ui.sheet = { kind: 'confirm', title: `Supprimer le compte de ${u.name} ?`, text: 'Sa bibliothèque, ses playlists et ses réglages seront effacés. Les titres du cache commun restent.', action: 'Supprimer',
    done: async () => { await attempt(() => del(`/api/admin/users/${u.id}`)); loadUsers() } } }

  // --- Historique ---
  const ERRORS = 'errors'
  interface Event { id: number; at: number; type: string; user: string | null; detail: string }
  const kinds: Record<string, { label: string; icon: string }> = {
    download: { label: 'Téléchargement', icon: 'download' }, download_failed: { label: 'Téléchargement échoué', icon: 'block' },
    evict: { label: 'Nettoyage du cache', icon: 'trash' }, cache: { label: 'Taille du cache', icon: 'edit' }, search: { label: 'Recherche', icon: 'search' },
    role: { label: 'Droits', icon: 'person' }, register: { label: 'Inscription', icon: 'person' }, login: { label: 'Connexion', icon: 'person' }, login_failed: { label: 'Connexion refusée', icon: 'block' },
    invite: { label: 'Invitation', icon: 'link' }, user_deleted: { label: 'Compte supprimé', icon: 'trash' }, password: { label: 'Mot de passe', icon: 'edit' },
    import: { label: 'Import', icon: 'playlistAdd' }, mix: { label: 'Mix du jour', icon: 'sparkle' }, trip: { label: 'Trajet', icon: 'route' },
  }
  const filters = [
    ['', 'Tout'], ['download,download_failed,evict,cache', 'Téléchargements'], ['search', 'Recherches'],
    ['register,login,login_failed,invite,user_deleted,password,role', 'Comptes'], ['import,mix,trip', 'Playlists'], [ERRORS, 'Erreurs des appareils'],
  ]
  let filter = $state('')

  // --- Erreurs des appareils : ce que le site et l'app Android rencontrent chez les utilisateurs, une ligne par erreur ---
  interface ClientError { id: number; first: number; at: number; user: string; client: 'web' | 'android'; version: string; device: string; kind: string; message: string; detail: string; count: number }
  const errorKinds: Record<string, { label: string; icon: string }> = {
    connexion: { label: 'Connexion', icon: 'offline' }, son: { label: 'Son', icon: 'note' }, bluetooth: { label: 'Bluetooth', icon: 'radio' },
    autorisation: { label: 'Autorisation', icon: 'block' }, stockage: { label: 'Stockage', icon: 'download' }, synchro: { label: 'Synchronisation', icon: 'repeat' },
    plantage: { label: 'Plantage', icon: 'bolt' }, autre: { label: 'Autre', icon: 'more' },
  }
  let errorKind = $state('')
  let errors = $state<ClientError[] | null>(null)
  async function loadErrors() {
    const kind = errorKind
    try {
      const list = await get<ClientError[]>(`/api/admin/errors?kinds=${kind}`)
      if (kind === errorKind) errors = list
    } catch (e) {
      toast((e as Error).message)
      errors ??= []
    }
  }
  const clearErrors = () => { ui.sheet = { kind: 'confirm', title: 'Vider la liste des erreurs ?', text: 'Toutes les erreurs signalées par les appareils seront effacées. Celles qui se reproduisent reviendront.', action: 'Vider',
    done: async () => { await attempt(() => del('/api/admin/errors')); errors = null; loadErrors() } } }
  let events = $state<Event[] | null>(null)
  let more = $state(false)
  let loading = $state(false)
  async function loadEvents(reset: boolean) {
    const types = filter
    const before = reset ? undefined : events?.at(-1)?.id
    loading = true
    try {
      const list = await get<Event[]>(`/api/admin/events?types=${types}${before ? `&before=${before}` : ''}`)
      if (types !== filter) return // le filtre a changé pendant la requête
      events = reset ? list : [...(events ?? []), ...list]
      more = list.length === 100
    } catch (e) {
      toast((e as Error).message)
      events ??= []
    } finally {
      loading = false
    }
  }

  // --- Disque ---
  interface Disk { total: number; free: number; limit: number; items: { type: string; label: string; bytes: number; count: number }[] }
  let disk = $state<Disk | null>(null)
  /** Taille du cache audio en Go : celle du champ, et celle que le serveur applique. */
  let limitGb = $state<number | null>(null)
  let savedGb = $state(0)
  const loadDisk = () => get<Disk>('/api/admin/disk').then(d => { disk = d; limitGb = savedGb = Math.round(d.limit / 1024 ** 3 * 10) / 10 }).catch(e => toast(e.message))
  function saveLimit() {
    if (!limitGb || limitGb < 0.1) return toast('La taille du cache doit être d\'au moins 0,1 Go')
    const limitMb = Math.round(limitGb * 1024)
    const done = async () => { if (await attempt(() => put('/api/admin/cache', { limitMb }))) toast('Taille du cache enregistrée'); loadDisk() }
    if (limitMb * 1024 ** 2 >= audio) return void done()
    ui.sheet = { kind: 'confirm', title: `Réduire le cache audio à ${size(limitMb * 1024 ** 2)} ?`, action: 'Réduire', done,
      text: `Il occupe ${size(audio)} : les titres écoutés il y a le plus longtemps seront retirés du serveur. Ceux gardés hors-ligne restent.` }
  }
  const onde = $derived(disk?.items.reduce((sum, i) => sum + i.bytes, 0) ?? 0)
  const audio = $derived(disk?.items.filter(i => i.type === 'audio').reduce((sum, i) => sum + i.bytes, 0) ?? 0)
  /** Lignes du tableau : ce que garde Onde, puis le reste du disque. */
  const rows = $derived(disk ? [
    ...disk.items.map(i => ({ label: i.label, bytes: i.bytes, detail: i.type === 'audio' ? `${i.count} titres` : i.type === 'covers' ? `${i.count} images` : '', other: false })),
    { label: 'Autres fichiers du disque', bytes: Math.max(0, disk.total - disk.free - onde), detail: 'Hors Onde', other: true },
    { label: 'Espace libre', bytes: disk.free, detail: '', other: true },
  ] : [])
  const share = (bytes: number) => (disk && disk.total > 0 ? (bytes / disk.total) * 100 : 0)
  const percent = (bytes: number) => { const p = share(bytes); return p > 0 && p < 1 ? '< 1 %' : `${Math.round(p)} %` }

  $effect(() => {
    if (tab === 'utilisateurs') loadUsers()
    else if (tab === 'disque') loadDisk()
    else if (filter === ERRORS) { errorKind; loadErrors() }
    else { filter; loadEvents(true) }
  })
</script>

{#if tab === 'utilisateurs'}
  <div class="pills" style="padding-block: 8px">
    {#each sections as [id, label]}
      <button class="pill-tab" class:on={section === id} onclick={() => { section = id }}>{label}{id === 'comptes' && users ? ` (${users.length})` : ''}</button>
    {/each}
  </div>
  {#if section !== 'comptes'}
    {#key section}<Invites admin show={section === 'invitations' ? 'pending' : 'past'} />{/key}
  {:else if users === null}
    <span class="spinner center" style="display: block"></span>
  {:else}
    {#each users.slice(page * PAGE, (page + 1) * PAGE) as u (u.id)}
      <div class="setting compact"><Icon name="person" />
        <span class="grow line"><span class="ellipsis">{u.name}</span>
          <span class="status-chip" class:on={u.admin}>{u.admin ? 'Administrateur' : 'Membre'}</span>
          <span class="muted small">inscrit le {day(u.created)} · {u.seen ? `vu le ${moment(u.seen)}` : 'jamais vu'}</span></span>
        {#if u.id !== app.user?.id}
          <button class="btn text" onclick={() => setAdmin(u, !u.admin)}>{u.admin ? 'Rétrograder' : 'Promouvoir'}</button>
          <button class="icon-btn" aria-label="Supprimer le compte de {u.name}" title="Supprimer le compte" onclick={() => removeUser(u)}><Icon name="trash" /></button>
        {/if}</div>
    {/each}
    <Pager bind:page count={users.length} size={PAGE} />
  {/if}
{:else if tab === 'historique'}
  <div class="pills" style="padding-block: 8px">
    {#each filters as [types, label]}
      <button class="pill-tab" class:on={filter === types} onclick={() => { if (filter !== types) { events = null; filter = types } }}>{label}</button>
    {/each}
  </div>
  {#if filter === ERRORS}
    <div class="row" style="gap: 0; padding-right: 12px">
      <div class="pills grow" style="padding-block: 4px 8px">
        <button class="pill-tab" class:on={errorKind === ''} onclick={() => { if (errorKind !== '') { errors = null; errorKind = '' } }}>Toutes</button>
        {#each Object.entries(errorKinds) as [id, k]}
          <button class="pill-tab" class:on={errorKind === id} onclick={() => { if (errorKind !== id) { errors = null; errorKind = id } }}>{k.label}</button>
        {/each}
      </div>
      <button class="btn text" disabled={!errors?.length} onclick={clearErrors}>Vider</button>
    </div>
    {#if errors === null}
      <span class="spinner center" style="display: block"></span>
    {:else}
      {#each errors as e (e.id)}
        {@const kind = errorKinds[e.kind] ?? errorKinds.autre}
        <div class="setting" style="align-items: flex-start"><Icon name={kind.icon} />
          <span class="grow">
            <span class="line"><span style="overflow-wrap: anywhere">{e.message}</span>{#if e.count > 1}<span class="status-chip on">{e.count} fois</span>{/if}</span>
            <span class="muted small" style="display: block">{kind.label} · {e.user} · {e.client === 'android' ? 'App Android' : 'Site'} {e.version}{e.device ? ` · ${e.device}` : ''}</span>
            {#if e.detail}<span class="muted small" style="display: block; overflow-wrap: anywhere">{e.detail}</span>{/if}
            {#if e.count > 1}<span class="muted small" style="display: block">Première fois le {moment(e.first)}</span>{/if}
          </span>
          <span class="muted small" style="flex: none">{moment(e.at)}</span></div>
      {:else}
        <p class="pad muted small" style="padding-block: 24px">Aucune erreur signalée. Le site et l'app Android envoient ici ce qu'ils rencontrent : coupures de réseau, lecture impossible, autorisations refusées, plantages.</p>
      {/each}
    {/if}
  {:else if events === null}
    <span class="spinner center" style="display: block"></span>
  {:else}
    {#each events as e (e.id)}
      {@const kind = kinds[e.type] ?? { label: e.type, icon: 'note' }}
      <div class="setting" style="align-items: flex-start"><Icon name={kind.icon} />
        <span class="grow"><span style="display: block">{kind.label}{e.user ? ` · ${e.user}` : ''}</span>
          {#if e.detail}<span class="muted small" style="display: block; overflow-wrap: anywhere">{e.detail}</span>{/if}</span>
        <span class="muted small" style="flex: none">{moment(e.at)}</span></div>
    {:else}
      <p class="pad muted small" style="padding-block: 24px">Aucun événement pour l'instant. Le journal commence à la mise à jour du serveur.</p>
    {/each}
    {#if more}<div class="pad" style="padding-block: 12px; text-align: center"><button class="btn tonal" disabled={loading} onclick={() => loadEvents(false)}>Voir plus ancien</button></div>{/if}
  {/if}
{:else if disk === null}
  <span class="spinner center" style="display: block"></span>
{:else}
  <div class="card" style="display: block">
    <div style="font-size: 22px; font-weight: 600">{size(disk.total - disk.free)} utilisés sur {size(disk.total)}</div>
    <div class="muted small">dont {size(onde)} pour Onde · {size(disk.free)} libres</div>
    <div class="meter" style="margin-top: 12px" role="img" aria-label="{percent(disk.total - disk.free)} du disque utilisés, dont {percent(onde)} par Onde">
      <span style:width="{share(onde)}%"></span><span class="other" style:width="{share(disk.total - disk.free - onde)}%"></span>
    </div>
  </div>
  <div class="label">Occupation par type</div>
  {#each rows as r (r.label)}
    <div class="setting" style="display: block">
      <div class="row"><span class="grow">{r.label}{#if r.detail}<span class="muted small"> · {r.detail}</span>{/if}</span><span>{size(r.bytes)}</span><span class="muted small" style="width: 48px; text-align: right">{percent(r.bytes)}</span></div>
      <div class="meter thin" style="margin-top: 6px"><span class:other={r.other} style:width="{share(r.bytes)}%"></span></div>
    </div>
  {/each}
  <div class="label">Cache audio</div>
  <label class="setting"><span class="grow">Taille maximale<span class="muted small" style="display: block">{size(audio)} sur {size(disk.limit)} autorisés. Au-delà, les titres écoutés il y a le plus longtemps partent en premier.</span></span>
    <input class="field" type="number" min="0.1" step="any" inputmode="decimal" style="width: 88px" bind:value={limitGb} onkeydown={e => { if (e.key === 'Enter') saveLimit() }} /><span>Go</span>
    <button class="btn text" disabled={limitGb === savedGb} onclick={saveLimit}>Enregistrer</button></label>
{/if}
