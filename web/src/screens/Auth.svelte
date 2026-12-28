<script lang="ts">
  import { get, post } from '../lib/api'
  import { attempt } from '../lib/store.svelte'

  /** Jeton d'invitation quand on arrive par un lien d'inscription. */
  let { token = '' }: { token?: string } = $props()
  let name = $state('')
  let password = $state('')
  let busy = $state(false)
  let invite = $state<{ valid: boolean; admin: boolean; first?: boolean } | null>(null)
  $effect(() => {
    if (token) get<NonNullable<typeof invite>>(`/api/auth/invites/${encodeURIComponent(token)}`).then(i => { invite = i }).catch(() => { invite = { valid: false, admin: false } })
  })

  async function submit(e: Event) {
    e.preventDefault()
    busy = true
    const ok = await attempt(() => (token ? post('/api/auth/register', { token, name, password }) : post('/api/auth/login', { name, password })))
    busy = false
    if (!ok) return
    // On repart d'une page neuve : l'état du compte se charge comme à chaque ouverture.
    history.replaceState(null, '', '/')
    location.reload()
  }
</script>

<form class="auth" onsubmit={submit}>
  <img src="/icon.svg" alt="" />
  <h1>Onde</h1>
  {#if token && invite === null}
    <span class="spinner center"></span>
  {:else if token && !invite?.valid}
    <p class="muted" style="text-align: center">Ce lien d'invitation n'est plus valable : il a déjà servi ou il a expiré. Demande-en un nouveau.</p>
    <a class="btn tonal" href="/">Se connecter</a>
  {:else}
    <p class="muted" style="text-align: center">
      {token ? (invite?.first ? 'Crée le compte administrateur de ce serveur.' : invite?.admin ? 'Tu es invité comme administrateur : choisis ton nom et ton mot de passe.' : 'Tu es invité : choisis ton nom et ton mot de passe.') : 'Connecte-toi pour retrouver ta musique.'}
    </p>
    <input class="field" bind:value={name} placeholder="Nom" autocomplete="username" autocapitalize="none" required />
    <input class="field" bind:value={password} type="password" placeholder={token ? 'Mot de passe (8 caractères au moins)' : 'Mot de passe'}
      autocomplete={token ? 'new-password' : 'current-password'} minlength={token ? 8 : undefined} required />
    <button class="btn" disabled={busy}>{token ? 'Créer mon compte' : 'Se connecter'}</button>
    {#if !token}<p class="muted small" style="text-align: center">Pas de compte ? L'inscription se fait sur invitation d'un membre.</p>{/if}
  {/if}
</form>
