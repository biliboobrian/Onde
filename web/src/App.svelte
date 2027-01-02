<script lang="ts">
  import { onMount, untrack } from 'svelte'
  import { MediaQuery } from 'svelte/reactivity'
  import { coverUrl, isStation } from './lib/api'
  import { initCache, syncPinned } from './lib/cache.svelte'
  import { changesSince, updatedFrom } from './lib/changelog'
  import { watchDrag } from './lib/drag'
  import { go, ui } from './lib/nav.svelte'
  import { applyEq, currentTrack, restore, toggle } from './lib/player.svelte'
  import { app, start } from './lib/store.svelte'
  import Icon from './ui/Icon.svelte'
  import MiniPlayer from './ui/MiniPlayer.svelte'
  import Player from './ui/Player.svelte'
  import Sheets from './ui/Sheets.svelte'
  import Artist from './screens/Artist.svelte'
  import Auth from './screens/Auth.svelte'
  import Car from './screens/Car.svelte'
  import Home from './screens/Home.svelte'
  import Library from './screens/Library.svelte'
  import Playlist from './screens/Playlist.svelte'
  import Remote from './screens/Remote.svelte'
  import Search from './screens/Search.svelte'
  import Settings from './screens/Settings.svelte'
  import Stations from './screens/Stations.svelte'

  const wide = new MediaQuery('(min-width: 900px)')
  const systemLight = new MediaQuery('(prefers-color-scheme: light)')
  let ready = $state(false)
  // Change à chaque nouvelle teinte, pour repeindre la barre du système.
  let hue = $state(0)
  let content = $state<HTMLElement>()
  const route = $derived(ui.route)
  const track = $derived(currentTrack())
  const tabs = [['accueil', 'Accueil', 'home'], ['recherche', 'Recherche', 'search'], ['bibliotheque', 'Bibliothèque', 'library']]
  const tab = $derived(['playlist', 'bibliotheque'].includes(route.name) ? 'bibliotheque' : ['recherche', 'liste', 'artiste'].includes(route.name) ? 'recherche' : route.name === 'radios' ? 'accueil' : route.name)

  onMount(async () => {
    watchDrag()
    await start()
    if (!app.user) return
    await initCache()
    restore()
    applyEq()
    ready = true
    const since = updatedFrom()
    // Rien à annoncer à ce compte si les versions sorties depuis ne touchent que l'administration.
    if (since && changesSince(since, app.user.admin).length > 0) ui.sheet = { kind: 'news', since }
  })
  // Les titres gardés hors-ligne se téléchargent sur cet appareil dès que leur liste change.
  $effect(() => { app.pinned.size; if (ready) syncPinned() })
  $effect(() => { route; content?.scrollTo(0, 0) })

  // Thème : clair ou sombre, et teinte tirée de la pochette en cours.
  $effect(() => {
    const light = app.settings.theme === 'light' || (app.settings.theme === 'system' && systemLight.current)
    document.documentElement.classList.toggle('light', light)
    document.documentElement.classList.toggle('amoled', app.settings.amoled)
  })
  $effect(() => {
    // Le logo d'une station ne passe pas par le serveur : sa couleur ne peut pas être lue.
    const cover = app.settings.coverColors && track && !isStation(track.id) ? track.cover : undefined
    const root = document.documentElement.style
    // Sans suivi : lire « hue » ici relancerait cet effet sans fin.
    if (!cover) { root.removeProperty('--h'); untrack(() => { hue++ }); return }
    const img = new Image()
    img.onload = () => {
      try {
        const c = document.createElement('canvas')
        c.width = c.height = 24
        const g = c.getContext('2d')!
        g.drawImage(img, 0, 0, 24, 24)
        const px = g.getImageData(0, 0, 24, 24).data
        // Moyenne des teintes, pondérée par leur saturation : les gris ne comptent pas.
        let x = 0, y = 0
        for (let i = 0; i < px.length; i += 4) {
          const r = px[i] / 255, gr = px[i + 1] / 255, b = px[i + 2] / 255
          const max = Math.max(r, gr, b), d = max - Math.min(r, gr, b)
          if (d < 0.08) continue
          const h = (max === r ? ((gr - b) / d) % 6 : max === gr ? (b - r) / d + 2 : (r - gr) / d + 4) * Math.PI / 3
          x += Math.cos(h) * d
          y += Math.sin(h) * d
        }
        if (Math.hypot(x, y) > 4) root.setProperty('--h', String(Math.round((Math.atan2(y, x) * 180 / Math.PI + 360) % 360)))
        else root.removeProperty('--h')
        hue++
      } catch { /* image illisible : teinte habituelle */ }
    }
    img.src = coverUrl(cover)
    return () => { img.onload = null }
  })

  // La barre d'état du système (et la barre de titre de l'application installée) prend la couleur de ce qui est
  // affiché en haut de l'écran : le fond, ou le haut du dégradé quand le lecteur est ouvert en grand.
  $effect(() => {
    app.settings.theme; app.settings.amoled; systemLight.current; hue
    const top = ui.player && !ui.car && track && !wide.current ? '--container' : '--bg'
    const probe = document.createElement('i')
    probe.style.cssText = `position:fixed;visibility:hidden;background:var(${top})`
    document.body.append(probe)
    const color = getComputedStyle(probe).backgroundColor
    probe.remove()
    document.querySelector('meta[name="theme-color"]')?.setAttribute('content', color)
  })

  function key(e: KeyboardEvent) {
    const target = e.target as HTMLElement
    if (e.code !== 'Space' || ['INPUT', 'TEXTAREA', 'SELECT', 'BUTTON', 'A', 'SUMMARY'].includes(target.tagName)) return
    e.preventDefault()
    toggle()
  }
</script>

<svelte:window onkeydown={key} />

{#if app.user === undefined}
  <span class="spinner center" style="display: block; margin-top: 40dvh"></span>
{:else if app.user === null}
  <Auth token={route.name === 'inscription' ? route.arg : ''} />
{:else}
  <div class="shell" class:has-track={!!track}>
    <nav class="nav" aria-label="Navigation principale">
      {#each tabs as [id, label, icon]}
        <button class:on={tab === id} aria-current={tab === id ? 'page' : undefined} onclick={() => go(id === 'accueil' ? '' : id)}>
          <span class="pill"><Icon name={icon} /></span>{label}
        </button>
      {/each}
    </nav>
    <main class="content" bind:this={content}>
      {#if route.name === 'recherche'}<Search />
      {:else if route.name === 'bibliotheque'}<Library tab={route.arg} />
      {:else if route.name === 'playlist'}<Playlist id={Number(route.arg)} />
      {:else if route.name === 'liste'}<Remote url={route.arg} />
      {:else if route.name === 'artiste'}<Artist name={route.arg} />
      {:else if route.name === 'reglages'}<Settings />
      {:else if route.name === 'radios'}<Stations />
      {:else}<Home />{/if}
    </main>
    {#if track}
      {#if wide.current}<aside style="grid-area: player; min-height: 0"><Player /></aside>
      {:else}<MiniPlayer />{#if ui.player}<Player full />{/if}{/if}
    {/if}
  </div>
  {#if ui.car}<Car />{/if}
  <Sheets />
{/if}

<div class="toasts" aria-live="polite">
  {#each app.toasts as t (t.id)}<div class="toast">{t.text}</div>{/each}
</div>
