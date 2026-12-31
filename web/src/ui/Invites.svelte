<script lang="ts">
  import { del, get, post } from '../lib/api'
  import { ui } from '../lib/nav.svelte'
  import { attempt, toast } from '../lib/store.svelte'
  import Icon from './Icon.svelte'
  import Pager from './Pager.svelte'

  /**
   * Bouton de création et tableau des invitations. Avec `admin`, le bouton crée une invitation d'administrateur
   * et le tableau montre celles de tous les comptes ; sinon, celles du compte seulement. Avec `show`, une seule
   * des deux listes est affichée, par pages : celles en attente (avec le bouton de création) ou les terminées.
   */
  let { admin = false, show }: { admin?: boolean; show?: 'pending' | 'past' } = $props()
  const PAGE = 10
  let page = $state(0)

  interface Invite { id: number; created: number; expires: number; usedBy: string | null; admin: boolean; token: string | null; creator: string }
  let invites = $state<Invite[]>([])
  /** Invitation dont le lien est affiché en toutes lettres, quand le presse-papiers est refusé. */
  let shown = $state(0)

  const day = (ms: number) => new Date(ms).toLocaleDateString('fr-FR', { day: 'numeric', month: 'short' })
  const link = (token: string) => `${location.origin}/#/inscription/${token}`
  const status = (i: Invite) => (i.usedBy ? 'used' : i.expires < Date.now() ? 'expired' : 'pending')
  const pending = $derived(invites.filter(i => status(i) === 'pending'))
  const past = $derived(invites.filter(i => status(i) !== 'pending'))

  const load = () => get<Invite[]>(admin ? '/api/admin/invites' : '/api/invites').then(l => { invites = l }).catch(() => {})
  load()

  async function copy(id: number, token: string, done: string) {
    try { await navigator.clipboard.writeText(link(token)); toast(done); shown = 0 } catch { shown = id /* à recopier à la main */ }
  }
  const remove = (i: Invite) => { ui.sheet = { kind: 'confirm', title: 'Supprimer cette invitation ?', action: 'Supprimer',
    text: status(i) === 'pending' ? 'Son lien ne fonctionnera plus. La personne qui l\'a reçu ne pourra pas s\'inscrire avec.' : i.usedBy ? `Elle disparaît de la liste. Le compte de ${i.usedBy} n'est pas touché.` : 'Elle disparaît de la liste.',
    done: async () => { await attempt(() => del(`/api/invites/${i.id}`)); load() } } }
  async function create() {
    const r = await attempt(() => post<{ token: string }>(admin ? '/api/admin/invites' : '/api/invites'))
    if (!r) return
    await load()
    await copy(invites.find(i => i.token === r.token)?.id ?? 0, r.token, admin ? 'Lien d\'invitation administrateur copié' : 'Lien d\'invitation copié')
  }
</script>

{#if show !== 'past'}<button class="item" onclick={create}><Icon name="link" /><span class="grow">{admin ? 'Générer une invitation administrateur' : 'Inviter quelqu\'un'}
  <span class="muted small" style="display: block">{admin ? 'Lien à usage unique, valable 30 jours : le compte créé aura tous les droits sur ce serveur' : 'Crée un lien d\'inscription à usage unique, valable 30 jours'}</span></span></button>{/if}

{#snippet row(i: Invite)}
  {@const s = status(i)}
  <div class="setting compact">
    <span class:dim={s !== 'pending'} style="display: flex"><Icon name={s === 'used' ? 'check' : s === 'expired' ? 'block' : 'link'} /></span>
    <span class="grow line" class:dim={s !== 'pending'}>
      <span>{i.admin ? 'Administrateur' : 'Membre'}</span>
      <span class="status-chip" class:on={s === 'pending'}>{s === 'used' ? `Utilisée par ${i.usedBy}` : s === 'expired' ? 'Expirée' : 'En attente'}</span>
      <span class="muted small">créée le {day(i.created)}{admin ? ` par ${i.creator}` : ''}{s === 'pending' ? ` · valable jusqu'au ${day(i.expires)}` : s === 'expired' ? ` · expirée le ${day(i.expires)}` : ''}</span>
      {#if shown === i.id && i.token}<span class="small" style="flex-basis: 100%; word-break: break-all; color: var(--primary); user-select: all">{link(i.token)}</span>{/if}
    </span>
    {#if i.token}<button class="btn text" aria-label="Copier le lien de l'invitation du {day(i.created)}" onclick={() => copy(i.id, i.token!, 'Lien d\'invitation copié')}><Icon name="copy" size={20} /> Copier</button>{/if}
    <button class="icon-btn" aria-label="Supprimer l'invitation du {day(i.created)}" title="Supprimer l'invitation" onclick={() => remove(i)}><Icon name="trash" /></button>
  </div>
{/snippet}

{#if show}
  {@const list = show === 'pending' ? pending : past}
  <div class="label">{show === 'pending' ? 'Invitations en attente' : 'Invitations terminées'} ({list.length})</div>
  {#each list.slice(page * PAGE, (page + 1) * PAGE) as i (i.id)}{@render row(i)}{:else}<p class="pad muted small">{show === 'pending' ? 'Aucune invitation en attente.' : 'Aucune invitation utilisée ou expirée.'}</p>{/each}
  <Pager bind:page count={list.length} size={PAGE} />
{:else if invites.length}
  <div class="label">Invitations en attente ({pending.length})</div>
  {#each pending as i (i.id)}{@render row(i)}{:else}<p class="pad muted small">Aucune invitation en attente.</p>{/each}
  {#if past.length}
    <div class="label">Invitations terminées ({past.length})</div>
    {#each past as i (i.id)}{@render row(i)}{/each}
  {/if}
{/if}
