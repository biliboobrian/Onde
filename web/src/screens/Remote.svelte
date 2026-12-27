<script lang="ts">
  import { countLabel, get, post, q, type Remote, type Track } from '../lib/api'
  import { go, playFrom } from '../lib/nav.svelte'
  import { play } from '../lib/player.svelte'
  import { attempt, changed, toast } from '../lib/store.svelte'
  import Cover from '../ui/Cover.svelte'
  import Icon from '../ui/Icon.svelte'
  import TrackRow from '../ui/TrackRow.svelte'

  /** Playlist ou album d'un fournisseur, tel qu'il est publié chez lui. */
  let { url }: { url: string } = $props()
  let data = $state<(Remote & { tracks: Track[] }) | null>(null)
  let error = $state('')
  $effect(() => {
    const wanted = url
    data = null
    get<Remote & { tracks: Track[] }>(`/api/remote?url=${q(wanted)}`).then(d => { if (wanted === url) data = d }).catch(e => { error = e.message })
  })
  async function save() {
    if (!data) return
    const r = await attempt(() => post<{ id: number }>('/api/playlists', { name: data!.name, tracks: data!.tracks }))
    if (r) { toast('Playlist enregistrée dans ta bibliothèque'); changed(); go(`playlist/${r.id}`) }
  }
</script>

<div class="screen">
  <div class="title-bar">
    <button class="icon-btn" aria-label="Retour" onclick={() => history.back()}><Icon name="back" /></button>
    <h1 class="ellipsis">{data?.name ?? ''}</h1>
  </div>
  {#if data === null}
    {#if error}<div class="message"><p>{error}</p></div>{:else}<span class="spinner center" style="display: block"></span>{/if}
  {:else}
    <div class="row pad" style="align-items: flex-end; flex-wrap: wrap; padding-block: 8px 16px">
      <span style="width: 132px; display: flex"><Cover src={data.cover || data.tracks[0]?.cover} icon="queue" /></span>
      <span class="grow" style="min-width: 180px">
        <p>{data.author}</p>
        <p class="muted">{countLabel(data.tracks)}</p>
        <div class="row" style="padding-top: 12px; gap: 8px">
          <button class="btn" disabled={data.tracks.length === 0} onclick={() => play(data!.tracks)}><Icon name="play" /> Lire</button>
          <button class="icon-btn tonal" aria-label="Lecture aléatoire" onclick={() => play(data!.tracks, 0, { shuffle: true })}><Icon name="shuffle" /></button>
          <button class="btn tonal" disabled={data.tracks.length === 0} onclick={save}><Icon name="add" /> Enregistrer</button>
        </div>
      </span>
    </div>
    {#each data.tracks as t, i (t.id)}<TrackRow track={t} onclick={() => playFrom(data!.tracks, i)} />{/each}
  {/if}
</div>
