<script lang="ts">
  import { get, type Track } from '../lib/api'
  import { go, openPlayer, playFrom, playPlaylist, ui } from '../lib/nav.svelte'
  import { player, playStation, radioForStyle } from '../lib/player.svelte'
  import { install, installApp } from '../lib/install.svelte'
  import { app } from '../lib/store.svelte'
  import Icon from '../ui/Icon.svelte'
  import Media from '../ui/Media.svelte'
  import TrackRow from '../ui/TrackRow.svelte'

  let data = $state<{ history: Track[]; most: Track[]; liked: Track[] } | null>(null)
  let error = $state('')
  $effect(() => {
    app.version
    get<typeof data>('/api/home').then(d => { data = d; error = '' }).catch(e => { error = e.message })
  })
  const mix = $derived(app.playlists.find(p => p.id === app.mixId))
  const playlists = $derived(app.playlists.filter(p => p.id !== app.mixId))
  // Sur Android, un lien qui lance l'app native si elle est installée ; sinon le navigateur suit l'adresse de repli, qui télécharge son APK.
  const android = /android/i.test(navigator.userAgent)
  const nativeApp = `intent://ouvrir#Intent;scheme=onde;package=app.onde;S.browser_fallback_url=${encodeURIComponent(`${location.origin}/api/android`)};end`
  const hello = (() => { const h = new Date().getHours(); return h < 5 || h >= 18 ? 'Bonsoir' : 'Bonjour' })()
</script>

<div class="screen">
  <div class="title-bar">
    <h1>{hello}{app.user ? `, ${app.user.name}` : ''}</h1>
    {#if install.available}<button class="icon-btn" aria-label="Installer l'application" title="Installer l'application" onclick={installApp}><Icon name="install" /></button>{/if}
    {#if android}<a class="icon-btn" style="color: inherit" href={nativeApp} aria-label="Application Android" title="Ouvrir l'application Android, ou la télécharger"><Icon name="android" /></a>{/if}
    <button class="icon-btn" aria-label="Mode voiture" onclick={() => { ui.car = true }}><Icon name="car" /></button>
    <button class="icon-btn" aria-label="Réglages" onclick={() => go('reglages')}><Icon name="settings" /></button>
  </div>

  {#if !app.online}
    <div class="card"><Icon name="offline" /><span class="grow">Pas de réseau : seuls les titres déjà sur cet appareil peuvent jouer.</span></div>
  {/if}
  {#if app.importing > 0}
    <div class="card"><span class="spinner"></span><span class="grow">Import en cours : encore {app.importing} titres à retrouver.</span></div>
  {/if}

  {#if mix && mix.count > 0}
    <button class="card accent" onclick={() => go(`playlist/${mix.id}`)}>
      <Icon name="sparkle" size={32} />
      <span class="grow"><span style="display: block; font-weight: 700">Mix du jour</span><span class="muted small">{mix.count} titres choisis d'après tes écoutes</span></span>
      <span class="icon-btn filled" role="button" tabindex="0" aria-label="Lire le mix du jour"
        onclick={e => { e.stopPropagation(); playPlaylist(mix.id) }} onkeydown={e => { if (e.key === 'Enter') { e.stopPropagation(); playPlaylist(mix.id) } }}><Icon name="play" /></span>
    </button>
  {/if}
  <button class="card" onclick={() => { ui.sheet = { kind: 'trip' } }} disabled={app.preparing}>
    {#if app.preparing}<span class="spinner"></span>{:else}<Icon name="route" size={32} />{/if}
    <span class="grow"><span style="display: block; font-weight: 700">{app.preparing ? 'Trajet en préparation…' : 'Préparer un trajet'}</span>
      <span class="muted small">Une playlist de la durée de la route, gardée hors-ligne</span></span>
  </button>
  {#if app.online && app.settings.stations.length === 0}
    <button class="card" onclick={() => go('radios')}>
      <Icon name="radio" size={32} />
      <span class="grow"><span style="display: block; font-weight: 700">Radios en direct</span><span class="muted small">Les stations du monde entier, en continu</span></span>
    </button>
  {/if}

  {#if data === null}
    {#if error}<div class="message"><p>{error}</p></div>{:else}<span class="spinner center" style="display: block"></span>{/if}
  {:else}
    {#if data.history.length > 0}
      <div class="section"><h2>Écoutés récemment</h2></div>
      <div class="pages">
        {#each data.history as t, i (t.id)}<TrackRow track={t} onclick={() => playFrom(data!.history, i)} />{/each}
      </div>
    {:else}
      <div class="message"><span class="big"><Icon name="note" size={48} /></span><h2>Bienvenue sur Onde</h2>
        <p class="muted">Cherche un titre ou lance une radio ci-dessous : ta musique apparaîtra ici.</p>
        <button class="btn" style="margin-top: 12px" onclick={() => go('recherche')}><Icon name="search" /> Chercher</button></div>
    {/if}

    {#if playlists.length > 0}
      <div class="section"><h2 class="grow">Playlists</h2><button class="btn text" onclick={() => go('bibliotheque')}>Tout voir</button></div>
      <div class="shelf">
        {#each playlists as p (p.id)}<Media cover={p.cover} title={p.name} subtitle="{p.count} titres" icon="queue" stacked onclick={() => go(`playlist/${p.id}`)} />{/each}
      </div>
    {/if}

    {#if data.most.length > 0}
      <div class="section"><h2>Les plus écoutés</h2></div>
      <div class="shelf">
        {#each data.most as t, i (t.id)}<Media cover={t.cover} title={t.title} subtitle={t.artist} onclick={() => playFrom(data!.most, i)} />{/each}
      </div>
    {/if}

    {#if data.liked.length > 0}
      <div class="section"><h2 class="grow">Favoris</h2><button class="btn text" onclick={() => go('bibliotheque/favoris')}>Tout voir</button></div>
      <div class="shelf">
        {#each data.liked as t, i (t.id)}<Media cover={t.cover} title={t.title} subtitle={t.artist} onclick={() => playFrom(data!.liked, i)} />{/each}
      </div>
    {/if}
  {/if}

  {#if app.online && app.settings.stations.length > 0}
    <div class="section"><h2 class="grow">Radios en direct</h2><button class="btn text" onclick={() => go('radios')}>Chercher</button></div>
    <div class="shelf">
      {#each app.settings.stations as s (s.id)}<Media cover={s.logo} title={s.name} subtitle={s.detail} icon="radio" direct onclick={() => playStation(s)} />{/each}
    </div>
  {/if}

  {#if app.moods.length > 0 && app.online}
    <div class="section"><h2 class="grow">Radios</h2>{#if player.radioLoading}<span class="spinner"></span>{/if}</div>
    <div class="grid">
      {#each app.moods as m (m.name)}
        <button class="mood" style="background: linear-gradient(135deg, hsl({m.hue} 60% 42%), hsl({m.hue + 40} 60% 28%))" disabled={player.radioLoading}
          onclick={async () => { await radioForStyle(m.name, m.seeds); if (player.radio?.endsWith(m.name)) openPlayer() }}>{m.name}</button>
      {/each}
    </div>
  {/if}
</div>
