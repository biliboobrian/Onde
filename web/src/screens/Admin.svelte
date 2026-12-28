<script lang="ts">
  import { del, get, post, type User } from '../lib/api'
  import { ui } from '../lib/nav.svelte'
  import { app, attempt, toast } from '../lib/store.svelte'
  import Icon from '../ui/Icon.svelte'

  /** Onglets des réglages réservés à l'administrateur. */
  let { tab }: { tab: 'utilisateurs' | 'historique' | 'disque' } = $props()

  const size = (bytes: number) => (bytes >= 1024 ** 3 ? `${(bytes / 1024 ** 3).toFixed(1)} Go` : `${Math.round(bytes / 1024 ** 2)} Mo`)
  const day = (ms: number) => new Date(ms).toLocaleDateString('fr-FR', { day: 'numeric', month: 'short' })
  const moment = (ms: number) => new Date(ms).toLocaleString('fr-FR', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' })

  // --- Utilisateurs ---
  let users = $state<(User & { created: number })[] | null>(null)
  let adminLink = $state('')
  const loadUsers = () => get<NonNullable<typeof users>>('/api/admin/users').then(l => { users = l }).catch(e => { toast(e.message); users ??= [] })
  async function inviteAdmin() {
    const r = await attempt(() => post<{ token: string }>('/api/admin/invites'))
    if (!r) return
    adminLink = `${location.origin}/#/inscription/${r.token}`
    try { await navigator.clipboard.writeText(adminLink); toast('Lien d\'invitation administrateur copié') } catch { /* le lien reste affiché */ }
  }
  const removeUser = (u: User) => { ui.sheet = { kind: 'confirm', title: `Supprimer le compte de ${u.name} ?`, text: 'Sa bibliothèque, ses playlists et ses réglages seront effacés. Les titres du cache commun restent.', action: 'Supprimer',
    done: async () => { await attempt(() => del(`/api/admin/users/${u.id}`)); loadUsers() } } }

  // --- Historique ---
  interface Event { id: number; at: number; type: string; user: string | null; detail: string }
  const kinds: Record<string, { label: string; icon: string }> = {
    download: { label: 'Téléchargement', icon: 'download' }, download_failed: { label: 'Téléchargement échoué', icon: 'block' },
    evict: { label: 'Nettoyage du cache', icon: 'trash' }, search: { label: 'Recherche', icon: 'search' },
    register: { label: 'Inscription', icon: 'person' }, login: { label: 'Connexion', icon: 'person' }, login_failed: { label: 'Connexion refusée', icon: 'block' },
    invite: { label: 'Invitation', icon: 'link' }, user_deleted: { label: 'Compte supprimé', icon: 'trash' }, password: { label: 'Mot de passe', icon: 'edit' },
    import: { label: 'Import', icon: 'playlistAdd' }, mix: { label: 'Mix du jour', icon: 'sparkle' }, trip: { label: 'Trajet', icon: 'route' },
  }
  const filters = [
    ['', 'Tout'], ['download,download_failed,evict', 'Téléchargements'], ['search', 'Recherches'],
    ['register,login,login_failed,invite,user_deleted,password', 'Comptes'], ['import,mix,trip', 'Playlists'],
  ]
  let filter = $state('')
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
  const loadDisk = () => get<Disk>('/api/admin/disk').then(d => { disk = d }).catch(e => toast(e.message))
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
    else { filter; loadEvents(true) }
  })
</script>

{#if tab === 'utilisateurs'}
  <button class="item" onclick={inviteAdmin}><Icon name="link" /><span class="grow">Générer une invitation administrateur<span class="muted small" style="display: block">Lien à usage unique, valable 30 jours : le compte créé aura tous les droits sur ce serveur</span></span></button>
  {#if adminLink}<p class="pad small" style="word-break: break-all; color: var(--primary); user-select: all">{adminLink}</p>{/if}
  <div class="label">Comptes{users ? ` (${users.length})` : ''}</div>
  {#if users === null}
    <span class="spinner center" style="display: block"></span>
  {:else}
    {#each users as u (u.id)}
      <div class="setting"><Icon name="person" /><span class="grow">{u.name}<span class="muted small" style="display: block">{u.admin ? 'Administrateur · ' : ''}depuis le {day(u.created)}</span></span>
        {#if u.id !== app.user?.id}<button class="icon-btn" aria-label="Supprimer le compte de {u.name}" onclick={() => removeUser(u)}><Icon name="trash" /></button>{/if}</div>
    {/each}
  {/if}
{:else if tab === 'historique'}
  <div class="pills" style="padding-block: 8px">
    {#each filters as [types, label]}
      <button class="pill-tab" class:on={filter === types} onclick={() => { if (filter !== types) { events = null; filter = types } }}>{label}</button>
    {/each}
  </div>
  {#if events === null}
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
  <p class="pad muted small" style="padding-block: 12px">Cache audio : {size(audio)} sur {size(disk.limit)} autorisés. Au-delà, les titres écoutés il y a le plus longtemps partent en premier.</p>
{/if}
