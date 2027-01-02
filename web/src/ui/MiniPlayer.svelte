<script lang="ts">
  import { openPlayer } from '../lib/nav.svelte'
  import { currentStation, currentTrack, next, player, toggle } from '../lib/player.svelte'
  import Cover from './Cover.svelte'
  import Icon from './Icon.svelte'
  const t = $derived(currentTrack())
  const station = $derived(currentStation())
</script>

{#if t}
  <div class="mini">
    <button class="row grow" aria-label="Ouvrir le lecteur" onclick={openPlayer}>
      <span style="width: 48px; display: flex"><Cover src={t.cover} direct={!!station} icon={station ? 'radio' : 'note'} /></span>
      <span class="grow">
        <span class="ellipsis" style="display: block; font-weight: 600">{t.title}</span>
        <span class="muted small ellipsis" style="display: block">{station ? player.liveTitle ?? (t.artist ? `En direct · ${t.artist}` : 'En direct') : t.artist}</span>
      </span>
    </button>
    <button class="icon-btn" aria-label={player.playing ? 'Pause' : 'Lecture'} onclick={toggle}>
      {#if player.loading}<span class="spinner"></span>{:else}<Icon name={player.playing ? 'pause' : 'play'} size={30} />{/if}
    </button>
    <button class="icon-btn" aria-label="Titre suivant" disabled={!!station && player.queue.length <= player.index + 1} onclick={next}><Icon name="next" size={30} /></button>
    {#if !station}<span class="progress" style:width="{(player.position / Math.max(1, player.duration)) * 100}%"></span>{/if}
  </div>
{/if}

<style>
  .mini { position: fixed; left: calc(8px + env(safe-area-inset-left)); right: calc(8px + env(safe-area-inset-right)); bottom: calc(var(--nav) + 8px + env(safe-area-inset-bottom)); height: var(--mini); z-index: 6;
    display: flex; align-items: center; gap: 4px; padding: 0 8px 0 12px; border-radius: 16px; background: var(--container); overflow: hidden;
    box-shadow: 0 4px 16px rgb(0 0 0 / 0.3); }
  .progress { position: absolute; left: 0; bottom: 0; height: 3px; background: var(--primary); }
</style>
