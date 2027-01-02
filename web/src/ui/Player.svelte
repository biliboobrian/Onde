<script lang="ts">
  import { formatTime, sourceName } from '../lib/api'
  import { cached } from '../lib/cache.svelte'
  import { closePlayer, openArtist, ui } from '../lib/nav.svelte'
  import { currentStation, currentTrack, cycleRepeat, next, player, previous, seek, setVolume, startRadio, toggle, toggleShuffle } from '../lib/player.svelte'
  import { app, device, toggleLike, toggleStation } from '../lib/store.svelte'
  import Cover from './Cover.svelte'
  import Icon from './Icon.svelte'

  /** Plein écran sur téléphone ; colonne fixe à droite sur grand écran. */
  let { full = false }: { full?: boolean } = $props()
  const t = $derived(currentTrack())
  // Radio en direct : ni position, ni titre suivant, ni menu ; le cœur enregistre la station.
  const station = $derived(currentStation())
  const liked = $derived(station ? app.settings.stations.some(s => s.id === station.id) : !!t && app.liked.has(t.id))
  let dragging = $state<number | null>(null)
  /** Volume à retrouver quand le son est rétabli après l'avoir coupé. */
  let before = 1
  const mute = () => { if (device.volume > 0) { before = device.volume; setVolume(0) } else setVolume(before || 1) }
  const position = $derived(dragging ?? player.position)
  const upcoming = $derived(player.queue[player.index + 1]?.track)
</script>

{#if t}
  <div class="player" class:full>
    <div class="row top">
      {#if full}<button class="icon-btn" aria-label="Fermer le lecteur" onclick={closePlayer}><Icon name="down" /></button>{/if}
      <span class="grow muted small ellipsis" style:text-align={full ? 'center' : null}>{station ? 'Radio en direct' : player.radio ?? 'Lecture en cours'}</span>
      {#if station}{#if full}<span style="width: 44px"></span>{/if}
      {:else}<button class="icon-btn" aria-label="Actions pour ce titre" onclick={() => { ui.sheet = { kind: 'track', track: t } }}><Icon name="more" /></button>{/if}
    </div>

    <div class="art"><Cover src={t.cover} direct={!!station} icon={station ? 'radio' : 'note'} /></div>

    <div class="row">
      <span class="grow">
        <span class="title two-lines">{t.title}</span>
        {#if station}<span class="muted ellipsis" style="display: block">{player.liveTitle ?? t.artist}</span>
        {:else}<button class="muted ellipsis" style="display: block; max-width: 100%" onclick={() => openArtist(t.artist)}>{t.artist}</button>{/if}
      </span>
      <button class="icon-btn" aria-label={station ? (liked ? 'Retirer de mes stations' : 'Ajouter à mes stations') : liked ? 'Retirer des favoris' : 'Ajouter aux favoris'} aria-pressed={liked}
        style:color={liked ? 'var(--primary)' : null} onclick={() => (station ? toggleStation(station) : toggleLike(t))}>
        <Icon name="heart" filled={liked} />
      </button>
    </div>

    {#if station}
      <div class="row muted small live"><span class="dot" class:on={player.playing}></span>{player.loading ? 'Connexion…' : player.playing ? 'En direct' : 'En pause'}</div>
    {:else}
    <div>
      <input type="range" aria-label="Position dans le titre" min="0" max={Math.max(1, player.duration)} step="1" value={position}
        style="--fill: {(position / Math.max(1, player.duration)) * 100}%"
        oninput={e => { dragging = Number(e.currentTarget.value) }}
        onchange={e => { seek(Number(e.currentTarget.value)); dragging = null }} />
      <div class="row muted small" style="justify-content: space-between">
        <span>{formatTime(position)}</span>
        <span>{sourceName(t.id)}{cached.has(t.id) ? ' · sur l\'appareil' : ''}</span>
        <span>{formatTime(player.duration)}</span>
      </div>
    </div>
    {/if}

    <div class="row controls">
      <button class="icon-btn" aria-label="Lecture aléatoire" aria-pressed={player.shuffled} class:lit={player.shuffled} disabled={!!station} onclick={toggleShuffle}><Icon name="shuffle" /></button>
      <button class="icon-btn big" aria-label="Titre précédent" disabled={!!station && player.index === 0} onclick={previous}><Icon name="previous" size={36} /></button>
      <button class="icon-btn filled play" aria-label={player.playing ? 'Pause' : 'Lecture'} onclick={toggle}>
        {#if player.loading}<span class="spinner" style="border-top-color: var(--on-primary); border-color: transparent; border-top-color: var(--on-primary)"></span>
        {:else}<Icon name={player.playing ? 'pause' : 'play'} size={36} />{/if}
      </button>
      <button class="icon-btn big" aria-label="Titre suivant" disabled={!!station && !upcoming} onclick={next}><Icon name="next" size={36} /></button>
      <button class="icon-btn" aria-label="Répétition" aria-pressed={player.repeat > 0} class:lit={player.repeat > 0} disabled={!!station} onclick={cycleRepeat}><Icon name={player.repeat === 2 ? 'repeatOne' : 'repeat'} /></button>
    </div>

    <!-- Sur ordinateur seulement : un téléphone a ses boutons de volume. -->
    <div class="row volume">
      <button class="icon-btn" aria-label={device.volume > 0 ? 'Couper le son' : 'Rétablir le son'} onclick={mute}><Icon name={device.volume > 0 ? 'volume' : 'mute'} /></button>
      <input type="range" aria-label="Volume" min="0" max="1" step="0.01" value={device.volume} style="--fill: {device.volume * 100}%"
        oninput={e => setVolume(Number(e.currentTarget.value))} />
      <span class="muted small" style="width: 40px; text-align: right">{Math.round(device.volume * 100)} %</span>
    </div>

    <div class="row controls">
      <button class="icon-btn" aria-label="Minuteur de sommeil" class:lit={player.sleep !== null} onclick={() => { ui.sheet = { kind: 'sleep' } }}><Icon name="timer" /></button>
      <button class="icon-btn" aria-label="Égaliseur" class:lit={app.settings.equalizer && !station} disabled={!!station} onclick={() => { ui.sheet = { kind: 'eq' } }}><Icon name="eq" /></button>
      <button class="icon-btn" aria-label="Lancer une radio à partir de ce titre" disabled={!!station} onclick={() => startRadio(t)}><Icon name="radio" /></button>
      <button class="icon-btn" aria-label="Ajouter à une playlist" disabled={!!station} onclick={() => { ui.sheet = { kind: 'pick', tracks: [t] } }}><Icon name="playlistAdd" /></button>
      <button class="icon-btn" aria-label="File d'attente" disabled={!!station && !upcoming} onclick={() => { ui.sheet = { kind: 'queue' } }}><Icon name="queue" /></button>
    </div>

    {#if upcoming}
      <button class="row next" onclick={() => { ui.sheet = { kind: 'queue' } }}>
        <span class="muted small" style="flex: none">À suivre</span>
        <span class="grow small ellipsis">{upcoming.title} · {upcoming.artist}</span>
        <Icon name="up" size={18} />
      </button>
    {/if}
  </div>
{/if}

<style>
  .player { display: flex; flex-direction: column; gap: 16px; padding: 12px 24px 24px; height: 100%; overflow-y: auto; background: var(--surface); }
  .player.full { position: fixed; inset: 0; z-index: 20; padding-top: calc(12px + env(safe-area-inset-top)); padding-bottom: calc(24px + env(safe-area-inset-bottom));
    background: linear-gradient(var(--container), var(--bg) 70%); justify-content: space-between; }
  .top { margin-inline: -12px; min-height: 44px; }
  .art { align-self: center; width: min(100%, 46dvh); display: flex; }
  .art :global(.cover) { width: 100%; border-radius: 20px; box-shadow: 0 12px 40px rgb(0 0 0 / 0.35); }
  .title { font-size: 22px; font-weight: 700; }
  .controls { justify-content: space-between; }
  .play { width: 72px; height: 72px; }
  .big { width: 56px; height: 56px; }
  .lit { color: var(--primary); background: var(--container); }
  .volume { display: none; gap: 4px; margin-left: -10px; }
  @media (hover: hover) and (pointer: fine) { .volume { display: flex; } }
  .live { justify-content: center; gap: 8px; min-height: 44px; }
  .dot { width: 10px; height: 10px; border-radius: 50%; background: var(--muted); }
  .dot.on { background: var(--primary); }
  .next { padding: 12px 16px; border-radius: 12px; background: var(--surface2); }
</style>
