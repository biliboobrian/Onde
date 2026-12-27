<script lang="ts">
  import { countLabel, get, matches, post, type Track } from '../lib/api'
  import { cached } from '../lib/cache.svelte'
  import { go, playFrom, ui } from '../lib/nav.svelte'
  import { play } from '../lib/player.svelte'
  import { app, attempt, changed, toast } from '../lib/store.svelte'
  import Cover from '../ui/Cover.svelte'
  import Icon from '../ui/Icon.svelte'
  import TrackRow from '../ui/TrackRow.svelte'

  let { tab = '' }: { tab?: string } = $props()
  const tabs = [['', 'Playlists'], ['favoris', 'Favoris'], ['titres', 'Titres'], ['horsligne', 'Hors-ligne']]
  let tracks = $state<Track[] | null>(null)
  let filter = $state('')
  $effect(() => {
    app.version
    if (tab === '') return
    const kind = tab
    get<Track[]>(kind === 'favoris' ? '/api/liked' : '/api/library').then(list => { if (tab === kind) tracks = list }).catch(e => { toast(e.message); tracks ??= [] })
  })
  const shown = $derived((tracks ?? []).filter(t => (tab !== 'horsligne' || (app.pinned.has(t.id) || cached.has(t.id))) && (!filter || matches(t, filter))))

  function create() {
    ui.sheet = { kind: 'name', title: 'Nouvelle playlist', value: '', action: 'Créer', done: async name => {
      const r = await attempt(() => post<{ id: number }>('/api/playlists', { name }))
      if (r) { changed(); go(`playlist/${r.id}`) }
    } }
  }
</script>

<div class="screen">
  <div class="title-bar">
    <h1>Bibliothèque</h1>
    <button class="icon-btn" aria-label="Importer une playlist" onclick={() => { ui.sheet = { kind: 'import' } }}><Icon name="link" /></button>
    <button class="icon-btn" aria-label="Nouvelle playlist" onclick={create}><Icon name="add" /></button>
  </div>
  <div class="pills">
    {#each tabs as [id, label]}
      <button class="pill-tab" class:on={tab === id} onclick={() => { tracks = null; filter = ''; go(id ? `bibliotheque/${id}` : 'bibliotheque') }}>{label}</button>
    {/each}
  </div>

  {#if tab === ''}
    {#if app.importing > 0}
      <div class="card"><span class="spinner"></span><span class="grow">Import en cours : encore {app.importing} titres à retrouver.</span></div>
    {/if}
    {#each app.playlists as p (p.id)}
      <button class="track" onclick={() => go(`playlist/${p.id}`)}>
        <Cover src={p.cover} icon={p.id === app.mixId ? 'sparkle' : 'queue'} />
        <span class="grow"><span class="name ellipsis">{p.name}</span>
          <span class="sub muted small">{p.count} titres{p.offline ? ' · hors-ligne' : ''}</span></span>
        <Icon name="right" size={20} />
      </button>
    {:else}
      <div class="message"><span class="big"><Icon name="queue" size={48} /></span><h2>Aucune playlist</h2>
        <p class="muted">Crée-en une, ou importe-la depuis Deezer, Spotify ou un fichier CSV.</p>
        <button class="btn" style="margin-top: 12px" onclick={() => { ui.sheet = { kind: 'import' } }}><Icon name="link" /> Importer</button></div>
    {/each}
  {:else if tracks === null}
    <span class="spinner center" style="display: block"></span>
  {:else}
    <div class="row pad" style="padding-block: 8px">
      <input class="field grow" type="search" placeholder="Filtrer" bind:value={filter} style="height: 44px" />
      <button class="icon-btn tonal" aria-label="Lecture aléatoire" disabled={shown.length === 0} onclick={() => play(shown, 0, { shuffle: true })}><Icon name="shuffle" /></button>
      <button class="icon-btn filled" aria-label="Tout lire" disabled={shown.length === 0} onclick={() => play(shown)}><Icon name="play" /></button>
    </div>
    <p class="pad muted small">{countLabel(shown)}</p>
    {#each shown as t, i (t.id)}<TrackRow track={t} onclick={() => playFrom(shown, i)} />{:else}
      <div class="message"><p class="muted">{filter ? 'Aucun titre ne correspond.' : tab === 'favoris' ? 'Touche le cœur d\'un titre pour le retrouver ici.' : tab === 'horsligne' ? 'Aucun titre sur cet appareil pour l\'instant.' : 'Les titres que tu écoutes ou gardes apparaîtront ici.'}</p></div>
    {/each}
  {/if}
</div>
