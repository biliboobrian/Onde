<script lang="ts">
  import { formatTime, type Track } from '../lib/api'
  import { cached } from '../lib/cache.svelte'
  import { ui } from '../lib/nav.svelte'
  import { currentTrack, player } from '../lib/player.svelte'
  import { app } from '../lib/store.svelte'
  import Cover from './Cover.svelte'
  import Icon from './Icon.svelte'

  let { track, onclick, playlist, queueIndex, menu = true }:
    { track: Track; onclick: () => void; playlist?: number; queueIndex?: number; menu?: boolean } = $props()
  const active = $derived(queueIndex === undefined ? currentTrack()?.id === track.id : queueIndex === player.index)
  // Sans réseau, seuls les titres déjà sur l'appareil peuvent jouer.
  const dim = $derived(!app.online && !cached.has(track.id))
  const here = $derived(cached.has(track.id))
  const pinned = $derived(app.pinned.has(track.id))
</script>

<div class="track" class:active class:dim>
  <button class="row grow" {onclick}>
    <Cover src={track.cover} playing={active ? player.playing : undefined} />
    <span class="grow">
      <span class="name ellipsis">{track.title}</span>
      <span class="sub muted small ellipsis">
        {#if app.liked.has(track.id)}<span class="mark on" role="img" aria-label="Favori" title="Favori"><Icon name="heart" size={14} filled /></span>{/if}
        {#if pinned}<span class="mark" class:on={here} role="img" aria-label={here ? 'Gardé hors-ligne' : 'Hors-ligne, en attente de téléchargement'} title={here ? 'Gardé hors-ligne sur cet appareil' : 'Hors-ligne : en attente de téléchargement'}><Icon name={here ? 'downloaded' : 'download'} size={14} /></span>
        {:else if here}<span class="mark" role="img" aria-label="En cache" title="En cache sur cet appareil"><Icon name="bolt" size={14} /></span>{/if}
        {track.artist}{track.duration ? ` · ${formatTime(track.duration)}` : ''}</span>
    </span>
  </button>
  {#if menu}
    <button class="icon-btn" aria-label="Actions pour {track.title}" onclick={() => { ui.sheet = { kind: 'track', track, playlist, queueIndex } }}><Icon name="more" /></button>
  {/if}
</div>
