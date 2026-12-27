<script lang="ts">
  import { get, q, type Remote, type Track } from '../lib/api'
  import { openArtist, openRemote, playFrom } from '../lib/nav.svelte'
  import { play, player, radioForQuery } from '../lib/player.svelte'
  import Cover from '../ui/Cover.svelte'
  import Icon from '../ui/Icon.svelte'
  import Media from '../ui/Media.svelte'
  import TrackRow from '../ui/TrackRow.svelte'

  interface Artist { name: string; picture: string; songs: Track[]; albums: Remote[]; related: Track[] }
  let { name }: { name: string } = $props()
  let data = $state<Artist | null>(null)
  let error = $state('')
  let all = $state(false)
  $effect(() => {
    const wanted = name
    data = null
    error = ''
    all = false
    get<Artist>(`/api/artist?name=${q(wanted)}`).then(d => { if (wanted === name) data = d }).catch(e => { error = e.message })
  })
</script>

<div class="screen">
  <div class="title-bar">
    <button class="icon-btn" aria-label="Retour" onclick={() => history.back()}><Icon name="back" /></button>
    <h1 class="ellipsis">{data?.name ?? name}</h1>
  </div>
  {#if data === null}
    {#if error}<div class="message"><p>{error}</p></div>{:else}<span class="spinner center" style="display: block"></span>{/if}
  {:else}
    <div class="row pad" style="padding-block: 8px 16px; flex-wrap: wrap">
      <span style="width: 120px; display: flex"><Cover src={data.picture} round icon="person" /></span>
      <span class="row" style="gap: 8px">
        <button class="btn" disabled={data.songs.length === 0} onclick={() => play(data!.songs)}><Icon name="play" /> Lire</button>
        <button class="icon-btn tonal" aria-label="Lecture aléatoire" disabled={data.songs.length === 0} onclick={() => play(data!.songs, 0, { shuffle: true })}><Icon name="shuffle" /></button>
        <button class="btn tonal" disabled={player.radioLoading} onclick={() => radioForQuery(data!.name)}><Icon name="radio" /> Radio</button>
      </span>
    </div>
    {#if data.songs.length > 0}
      <div class="section"><h2 class="grow">Titres</h2>{#if data.songs.length > 5}<button class="btn text" onclick={() => { all = !all }}>{all ? 'Réduire' : 'Tout voir'}</button>{/if}</div>
      {#each all ? data.songs : data.songs.slice(0, 5) as t, i (t.id)}<TrackRow track={t} onclick={() => playFrom(data!.songs, i)} />{/each}
    {/if}
    {#if data.albums.length > 0}
      <div class="section"><h2>Albums</h2></div>
      <div class="shelf">{#each data.albums as a (a.url)}<Media cover={a.cover} title={a.name} subtitle={a.author} icon="queue" onclick={() => openRemote(a.url)} />{/each}</div>
    {/if}
    {#if data.related.length > 0}
      <div class="section"><h2>Artistes proches</h2></div>
      <div class="shelf">{#each data.related as t (t.id)}<Media cover={t.cover} title={t.artist} round icon="person" onclick={() => openArtist(t.artist)} />{/each}</div>
    {/if}
    {#if data.songs.length === 0 && data.albums.length === 0}<div class="message"><p class="muted">Rien trouvé pour cet artiste.</p></div>{/if}
  {/if}
</div>
