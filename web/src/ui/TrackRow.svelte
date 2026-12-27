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
</script>

<div class="track" class:active class:dim>
  <button class="row grow" {onclick}>
    <Cover src={track.cover} playing={active ? player.playing : undefined} />
    <span class="grow">
      <span class="name ellipsis">{track.title}</span>
      <span class="sub muted small ellipsis">{track.artist}{track.duration ? ` · ${formatTime(track.duration)}` : ''}</span>
    </span>
  </button>
  {#if app.pinned.has(track.id)}
    <span class="muted" title={cached.has(track.id) ? 'Disponible hors-ligne' : 'En attente de téléchargement'} style:color={cached.has(track.id) ? 'var(--primary)' : null}>
      <Icon name={cached.has(track.id) ? 'downloaded' : 'download'} size={18} />
    </span>
  {/if}
  {#if menu}
    <button class="icon-btn" aria-label="Actions pour {track.title}" onclick={() => { ui.sheet = { kind: 'track', track, playlist, queueIndex } }}><Icon name="more" /></button>
  {/if}
</div>
