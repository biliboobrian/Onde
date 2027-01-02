<script lang="ts">
  import { formatTime, get, type Track } from '../lib/api'
  import { cached } from '../lib/cache.svelte'
  import { standalone } from '../lib/install.svelte'
  import { playPlaylist, ui } from '../lib/nav.svelte'
  import { currentStation, currentTrack, next, play, player, playStation, previous, radioForQuery, radioForStyle, seek, toggle } from '../lib/player.svelte'
  import { app, attempt, toast, toggleLike, toggleStation } from '../lib/store.svelte'
  import { dictate, voiceAvailable } from '../lib/voice'
  import Cover from '../ui/Cover.svelte'
  import Icon from '../ui/Icon.svelte'

  // Mode voiture : de très grandes cibles, aucune liste à faire défiler, l'écran reste allumé.
  let page = $state<'home' | 'playing' | 'playlists' | 'radios'>(currentTrack() ? 'playing' : 'home')
  let pageNo = $state(0)
  // Place réellement disponible pour la liste : elle décide du nombre de colonnes et de lignes.
  let listWidth = $state(0)
  let listHeight = $state(0)
  let listening = $state(false)
  const t = $derived(currentTrack())
  const station = $derived(currentStation())
  const liked = $derived(station ? app.settings.stations.some(s => s.id === station.id) : !!t && app.liked.has(t.id))
  let dragging = $state<number | null>(null)
  const position = $derived(dragging ?? player.position)
  const rows = $derived(page === 'playlists' ? app.playlists.filter(p => p.id !== app.mixId && p.count > 0).map(p => ({ label: p.name, detail: `${p.count} titres`, run: () => playPlaylist(p.id, true) }))
    // Les stations en direct enregistrées passent devant les radios par style.
    : [...app.settings.stations.map(s => ({ label: s.name, detail: 'En direct', run: () => playStation(s) })),
      ...app.moods.map(m => ({ label: m.name, detail: 'Radio', run: () => radioForStyle(m.name, m.seeds) }))])
  // Une colonne par tranche de 280 px, une ligne par tranche de 80 px (12 px d'écart) : un téléphone couché en a deux de quatre.
  const columns = $derived(Math.max(1, Math.floor((listWidth + 12) / 292)))
  const lines = $derived(Math.max(1, Math.floor((listHeight + 12) / 92)))
  const perPage = $derived(columns * lines)
  const pages = $derived(Math.max(1, Math.ceil(rows.length / perPage)))
  // Tourner l'écran change la taille des pages : on reste sur la dernière plutôt que sur une page vide.
  const current = $derived(Math.min(pageNo, pages - 1))

  $effect(() => {
    let lock: any = null
    const hold = () => { (navigator as any).wakeLock?.request('screen').then((l: any) => { lock = l }).catch(() => {}) }
    hold()
    const again = () => { if (!document.hidden) hold() }
    document.addEventListener('visibilitychange', again)
    return () => { document.removeEventListener('visibilitychange', again); lock?.release?.() }
  })

  // Application installée : le mode voiture prend tout l'écran, barres du système comprises.
  $effect(() => {
    // Installée en plein écran (le cas depuis la 1.0.24), il n'y a rien à demander.
    if (!standalone || matchMedia('(display-mode: fullscreen)').matches) return
    document.documentElement.requestFullscreen?.({ navigationUI: 'hide' }).catch(() => {})
    return () => { if (document.fullscreenElement) document.exitFullscreen().catch(() => {}) }
  })

  const open = (p: typeof page) => { page = p; pageNo = 0 }
  async function start(action: () => unknown) { await action(); if (currentTrack()) open('playing') }
  async function voice() {
    listening = true
    const heard = await dictate()
    listening = false
    if (heard) { toast(`« ${heard} »`); start(() => radioForQuery(heard)) }
  }
  async function tracks(path: string, keep: (t: Track) => boolean, empty: string) {
    const list = (await attempt(() => get<Track[]>(path)))?.filter(keep) ?? []
    if (list.length === 0) toast(empty); else play(list, 0, { shuffle: true })
  }
</script>

<div class="car">
  <div class="row head">
    {#if page === 'home'}
      <button class="big-btn" aria-label="Quitter le mode voiture" onclick={() => { ui.car = false }}><Icon name="close" size={32} /></button>
      <h1 class="grow">Mode voiture</h1>
    {:else}
      <button class="big-btn" aria-label="Accueil du mode voiture" onclick={() => open('home')}><Icon name="apps" size={32} /></button>
      <h1 class="grow ellipsis">{page === 'playing' ? (station ? 'Radio en direct' : player.radio ?? 'Lecture') : page === 'playlists' ? 'Playlists' : 'Radios'}</h1>
    {/if}
    {#if t && page !== 'playing'}<button class="big-btn lit" aria-label="Lecture en cours" onclick={() => open('playing')}><Icon name="bars" size={32} /></button>{/if}
  </div>

  <div class="body">
  {#if page === 'home'}
    <div class="tiles">
      <button class="tile accent" disabled={!voiceAvailable || listening || !app.online} onclick={voice}>
        {#if listening}<span class="spinner"></span>{:else}<Icon name="mic" size={44} />{/if}<span>{listening ? 'J\'écoute…' : 'Dire un titre'}</span></button>
      <button class="tile" disabled={app.mixId < 0} onclick={() => start(() => playPlaylist(app.mixId))}><Icon name="sparkle" size={44} /><span>Mix du jour</span></button>
      <button class="tile" onclick={() => start(() => tracks('/api/liked', () => true, 'Aucun favori pour l\'instant'))}><Icon name="heart" size={44} /><span>Favoris</span></button>
      <button class="tile" onclick={() => open('playlists')}><Icon name="queue" size={44} /><span>Playlists</span></button>
      <button class="tile" disabled={!app.online} onclick={() => open('radios')}><Icon name="radio" size={44} /><span>Radios</span></button>
      <button class="tile" onclick={() => start(() => tracks('/api/library', x => cached.has(x.id), 'Aucun titre sur cet appareil'))}><Icon name="downloaded" size={44} /><span>Hors ligne</span></button>
    </div>
  {:else if page === 'playing'}
    {#if t}
      <div class="now">
        <div class="art"><Cover src={t.cover} direct={!!station} icon={station ? 'radio' : 'note'} /></div>
        <div class="side">
          <div>
            <p class="two-lines" style="font-size: 30px; font-weight: 700">{t.title}</p>
            <p class="muted ellipsis" style="font-size: 22px">{station ? player.liveTitle ?? t.artist : t.artist}</p>
          </div>
          {#if station}
            <p class="muted" style="font-size: 22px">{player.loading ? 'Connexion…' : player.playing ? 'En direct' : 'En pause'}</p>
          {:else}
          <div>
            <input class="seek" type="range" aria-label="Position dans le titre" min="0" max={Math.max(1, player.duration)} step="1" value={position}
              style="--fill: {(position / Math.max(1, player.duration)) * 100}%"
              oninput={e => { dragging = Number(e.currentTarget.value) }}
              onchange={e => { seek(Number(e.currentTarget.value)); dragging = null }} />
            <div class="row muted" style="justify-content: space-between; font-size: 18px">
              <span>{formatTime(position)}</span><span>{formatTime(player.duration)}</span>
            </div>
          </div>
          {/if}
          <div class="row controls" style="justify-content: space-between">
            <button class="big-btn" aria-label="Titre précédent" disabled={!!station} onclick={previous}><Icon name="previous" size={52} /></button>
            <button class="big-btn play" aria-label={player.playing ? 'Pause' : 'Lecture'} onclick={toggle}>
              {#if player.loading}<span class="spinner"></span>{:else}<Icon name={player.playing ? 'pause' : 'play'} size={60} />{/if}</button>
            <button class="big-btn" aria-label="Titre suivant" disabled={!!station} onclick={next}><Icon name="next" size={52} /></button>
            <button class="big-btn" aria-label={station ? 'Garder cette station' : 'Favori'} aria-pressed={liked} style:color={liked ? 'var(--primary)' : null} onclick={() => (station ? toggleStation(station) : toggleLike(t))}>
              <Icon name="heart" size={40} filled={liked} /></button>
          </div>
        </div>
      </div>
    {:else}
      <div class="message"><p class="muted" style="font-size: 22px">Rien en lecture</p></div>
    {/if}
  {:else}
    <div class="browse">
      <div class="list" bind:clientWidth={listWidth} bind:clientHeight={listHeight}
        style="grid-template-columns: repeat({columns}, minmax(0, 1fr)); grid-template-rows: repeat({lines}, minmax(0, 1fr))">
        {#each rows.slice(current * perPage, (current + 1) * perPage) as r (r.detail + r.label)}
          <button class="line" disabled={player.radioLoading} onclick={() => start(r.run)}>
            <span class="ellipsis">{r.label}</span><span class="muted detail">{r.detail}</span></button>
        {:else}
          <div class="message" style="grid-column: 1 / -1"><p class="muted" style="font-size: 22px">Rien à afficher</p></div>
        {/each}
      </div>
      <div class="pager">
        <button class="big-btn wide" aria-label="Page précédente" disabled={current === 0} onclick={() => { pageNo = current - 1 }}><Icon name="up" size={36} /></button>
        <span class="muted" style="text-align: center">{current + 1} / {pages}{player.radioLoading ? ' · recherche…' : ''}</span>
        <button class="big-btn wide" aria-label="Page suivante" disabled={current >= pages - 1} onclick={() => { pageNo = current + 1 }}><Icon name="down" size={36} /></button>
      </div>
    </div>
  {/if}
  </div>

  <!-- Téléphone couché : pas de titre, les trois boutons de navigation restent à droite, toujours à la même place. -->
  <nav class="side-nav" aria-label="Mode voiture">
    <button class="big-btn" aria-label="Quitter le mode voiture" onclick={() => { ui.car = false }}><Icon name="close" size={36} /></button>
    <button class="big-btn" class:lit={page === 'playing'} aria-label="Lecture en cours" disabled={!t} onclick={() => open('playing')}><Icon name="bars" size={36} /></button>
    <button class="big-btn" class:lit={page === 'home'} aria-label="Menu du mode voiture" onclick={() => open('home')}><Icon name="apps" size={36} /></button>
  </nav>
</div>

<style>
  .car { position: fixed; inset: 0; z-index: 25; background: var(--bg); display: flex; flex-direction: column; gap: 12px;
    padding: calc(12px + env(safe-area-inset-top)) calc(16px + env(safe-area-inset-right)) calc(16px + env(safe-area-inset-bottom)) calc(16px + env(safe-area-inset-left)); }
  .head h1 { font-size: 26px; }
  .big-btn { min-width: 76px; height: 76px; border-radius: 24px; display: flex; align-items: center; justify-content: center; background: var(--surface2); flex: none; }
  .big-btn.wide { width: 120px; }
  .big-btn.lit { background: var(--container); color: var(--primary); }
  .big-btn.play { width: 108px; height: 108px; border-radius: 36px; background: var(--primary); color: var(--on-primary); }
  .tiles { flex: 1; display: grid; grid-template-columns: repeat(2, 1fr); grid-auto-rows: 1fr; gap: 12px; min-height: 0; }
  .tile { border-radius: 28px; background: var(--surface2); display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 10px; font-size: 22px; font-weight: 600; }
  .tile.accent { background: var(--primary); color: var(--on-primary); }
  .now { flex: 1; display: flex; flex-direction: column; gap: 20px; min-height: 0; justify-content: space-evenly; }
  .art { align-self: center; width: min(70vw, 38dvh); display: flex; }
  .art :global(.cover) { width: 100%; border-radius: 24px; }
  .side { display: flex; flex-direction: column; gap: 24px; min-width: 0; }
  .seek { height: 56px; touch-action: none; }
  .seek::-webkit-slider-runnable-track { height: 20px; border-radius: 10px; }
  .seek::-moz-range-track { height: 20px; border-radius: 10px; }
  .seek::-moz-range-progress { height: 20px; border-radius: 10px; }
  .seek::-webkit-slider-thumb { width: 40px; height: 40px; margin-top: -10px; }
  .seek::-moz-range-thumb { width: 40px; height: 40px; }
  .body { flex: 1; min-width: 0; min-height: 0; display: flex; flex-direction: column; gap: 12px; }
  .side-nav { display: none; }
  .browse { flex: 1; min-height: 0; display: flex; flex-direction: column; gap: 12px; }
  .list { flex: 1; min-width: 0; min-height: 0; display: grid; gap: 12px; }
  .line { min-width: 0; min-height: 0; border-radius: 24px; background: var(--surface2); display: flex; align-items: center; gap: 16px; padding: 0 28px; font-size: 24px; font-weight: 600; }
  .line .ellipsis { flex: 1; min-width: 0; }
  .line .detail { font-size: 18px; }
  .pager { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
  @media (orientation: landscape) {
    .car { flex-direction: row; padding-top: calc(16px + env(safe-area-inset-top)); }
    .head { display: none; }
    .side-nav { display: flex; flex-direction: column; gap: 12px; flex: none; }
    .side-nav .big-btn { flex: 1; min-height: 0; width: 88px; height: auto; }
    .browse { flex-direction: row; }
    .pager { flex-direction: column; flex: none; width: 88px; }
    .pager .big-btn { flex: 1; min-height: 0; width: 88px; height: auto; }
    /* Le nom garde toute la largeur de sa case : le détail passe dessous. */
    .line { flex-direction: column; align-items: stretch; justify-content: center; gap: 2px; padding: 0 24px; }
    .line .ellipsis { flex: none; }
    .controls .big-btn { flex: 1 1 0; }
    .controls .big-btn.play { flex: 1.5 1 0; width: auto; min-width: 108px; }
    .tiles { grid-template-columns: repeat(3, 1fr); }
    .now { flex-direction: row; align-items: center; }
    .art { width: min(40vw, 62dvh); }
    .side { flex: 1; }
  }
</style>
