<script lang="ts">
  import { countLabel, del, get, matches, patch, post, put, type Track } from '../lib/api'
  import { cached } from '../lib/cache.svelte'
  import { go, playFrom, ui } from '../lib/nav.svelte'
  import { enqueue, play } from '../lib/player.svelte'
  import { app, attempt, changed, toast } from '../lib/store.svelte'
  import Cover from '../ui/Cover.svelte'
  import Icon from '../ui/Icon.svelte'
  import TrackRow from '../ui/TrackRow.svelte'

  interface Detail { id: number; name: string; offline: boolean; tracks: Track[]; wanted: { title: string; artist: string; missing: boolean }[] }
  let { id }: { id: number } = $props()
  let data = $state<Detail | null>(null)
  let error = $state('')
  let filter = $state('')
  let sort = $state('ordre')
  let arranging = $state(false)
  $effect(() => {
    app.version
    const wanted = id
    get<Detail>(`/api/playlists/${wanted}`).then(d => { if (wanted === id) { data = d; error = '' } }).catch(e => { error = e.message })
  })

  const shown = $derived.by(() => {
    let list = (data?.tracks ?? []).filter(t => !filter || matches(t, filter))
    if (sort === 'titre') list = [...list].sort((a, b) => a.title.localeCompare(b.title, 'fr'))
    else if (sort === 'artiste') list = [...list].sort((a, b) => a.artist.localeCompare(b.artist, 'fr') || a.title.localeCompare(b.title, 'fr'))
    else if (sort === 'recent') list = [...list].reverse()
    return list
  })
  const searching = $derived(data?.wanted.filter(w => !w.missing).length ?? 0)
  const missing = $derived(data?.wanted.filter(w => w.missing) ?? [])
  const ready = $derived((data?.tracks ?? []).filter(t => cached.has(t.id)).length)
  const isMix = $derived(id === app.mixId)

  async function shift(i: number, by: number) {
    if (!data) return
    const list = [...data.tracks]
    ;[list[i], list[i + by]] = [list[i + by], list[i]]
    data.tracks = list
    await attempt(() => put(`/api/playlists/${id}/order`, { ids: list.map(t => t.id) }))
  }
  async function setOffline(offline: boolean) {
    if (await attempt(() => patch(`/api/playlists/${id}`, { offline }))) {
      toast(offline ? 'Playlist gardée hors-ligne : téléchargement sur cet appareil' : 'Playlist retirée du hors-ligne')
      changed()
    }
  }
  const rename = () => { ui.sheet = { kind: 'name', title: 'Renommer la playlist', value: data?.name ?? '', action: 'Renommer', done: async name => { await attempt(() => patch(`/api/playlists/${id}`, { name })); changed() } } }
  const remove = () => { ui.sheet = { kind: 'confirm', title: 'Supprimer la playlist ?', text: `« ${data?.name} » sera supprimée. Les titres restent dans ta bibliothèque.`, action: 'Supprimer',
    done: async () => { await attempt(() => del(`/api/playlists/${id}`)); changed(); go('bibliotheque') } } }
  async function wanted(action: 'retry' | 'forget') { await attempt(() => post(`/api/playlists/${id}/wanted`, { action })); changed() }
</script>

<div class="screen">
  <div class="title-bar">
    <button class="icon-btn" aria-label="Retour" onclick={() => history.back()}><Icon name="back" /></button>
    <h1 class="ellipsis">{data?.name ?? ''}</h1>
    {#if data}
      <button class="icon-btn" aria-label="Renommer" onclick={rename}><Icon name="edit" /></button>
      <button class="icon-btn" aria-label="Supprimer la playlist" onclick={remove}><Icon name="trash" /></button>
    {/if}
  </div>

  {#if data === null}
    {#if error}<div class="message"><p>{error}</p></div>{:else}<span class="spinner center" style="display: block"></span>{/if}
  {:else}
    <div class="row pad" style="align-items: flex-end; flex-wrap: wrap; padding-block: 8px 16px">
      <span style="width: 132px; display: flex"><Cover src={data.tracks[0]?.cover} icon={isMix ? 'sparkle' : 'queue'} /></span>
      <span class="grow" style="min-width: 180px">
        <p class="muted small">{isMix ? 'Renouvelé chaque nuit d\'après tes écoutes' : 'Playlist'}</p>
        <p class="muted">{countLabel(data.tracks)}</p>
        {#if data.offline}<p class="small" style="color: var(--primary)">Hors-ligne : {ready} / {data.tracks.length} sur cet appareil</p>{/if}
        <div class="row" style="padding-top: 12px; gap: 8px">
          <button class="btn" disabled={data.tracks.length === 0} onclick={() => play(shown)}><Icon name="play" /> Lire</button>
          <button class="icon-btn tonal" aria-label="Lecture aléatoire" disabled={data.tracks.length === 0} onclick={() => play(shown, 0, { shuffle: true })}><Icon name="shuffle" /></button>
          <button class="icon-btn tonal" aria-label={data.offline ? 'Ne plus garder hors-ligne' : 'Garder hors-ligne'} aria-pressed={data.offline}
            style:color={data.offline ? 'var(--primary)' : null} onclick={() => setOffline(!data!.offline)}><Icon name={data.offline ? 'downloaded' : 'download'} /></button>
          <button class="icon-btn tonal" aria-label="Ajouter à la file d'attente" disabled={data.tracks.length === 0} onclick={() => enqueue(shown)}><Icon name="queue" /></button>
        </div>
      </span>
    </div>

    {#if searching > 0}
      <div class="card"><span class="spinner"></span><span class="grow">Encore {searching} titres à retrouver : la playlist se complète toute seule.</span></div>
    {/if}
    {#if missing.length > 0}
      <details class="card" style="display: block">
        <summary>{missing.length} titres introuvables</summary>
        {#each missing as w}<p class="muted small" style="padding-top: 6px">{w.title} · {w.artist}</p>{/each}
        <div class="row" style="padding-top: 12px">
          <button class="btn tonal" onclick={() => wanted('retry')}>Réessayer</button>
          <button class="btn text" onclick={() => wanted('forget')}>Oublier</button>
        </div>
      </details>
    {/if}

    {#if data.tracks.length > 1}
      <div class="row pad" style="padding-block: 4px 8px; gap: 8px">
        <input class="field grow" type="search" placeholder="Filtrer" bind:value={filter} style="height: 44px" disabled={arranging} />
        <select class="field" aria-label="Tri" bind:value={sort} disabled={arranging}>
          <option value="ordre">Ordre de la playlist</option><option value="recent">Derniers ajoutés</option>
          <option value="titre">Titre</option><option value="artiste">Artiste</option>
        </select>
        <button class="icon-btn" class:tonal={arranging} aria-label="Réorganiser" aria-pressed={arranging} disabled={sort !== 'ordre' || !!filter}
          onclick={() => { arranging = !arranging }}><Icon name="sort" /></button>
      </div>
    {/if}

    {#each shown as t, i (t.id)}
      {#if arranging}
        <div class="row" style="gap: 0">
          <span class="grow"><TrackRow track={t} menu={false} onclick={() => playFrom(shown, i)} /></span>
          <button class="icon-btn" aria-label="Monter" disabled={i === 0} onclick={() => shift(i, -1)}><Icon name="up" /></button>
          <button class="icon-btn" aria-label="Descendre" disabled={i === shown.length - 1} onclick={() => shift(i, 1)}><Icon name="down" /></button>
        </div>
      {:else}
        <TrackRow track={t} playlist={id} onclick={() => playFrom(shown, i)} />
      {/if}
    {:else}
      <div class="message"><p class="muted">{filter ? 'Aucun titre ne correspond.' : searching > 0 ? 'Les premiers titres arrivent…' : 'Cette playlist est vide : ajoute des titres depuis leur menu.'}</p></div>
    {/each}
  {/if}
</div>
