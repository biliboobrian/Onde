<script lang="ts">
  import { get, q, type Remote, type Track } from '../lib/api'
  import { openRemote, playFrom, search as s } from '../lib/nav.svelte'
  import { player, radioForQuery } from '../lib/player.svelte'
  import { addSearch, app, attempt, saveSetting, toast } from '../lib/store.svelte'
  import { listen, voiceAvailable } from '../lib/voice'
  import Cover from '../ui/Cover.svelte'
  import Icon from '../ui/Icon.svelte'
  import TrackRow from '../ui/TrackRow.svelte'

  let suggestions = $state<string[]>([])
  let focused = $state(false)
  let listening = $state(false)
  let timer = 0
  let run = 0

  function typed() {
    clearTimeout(timer)
    const text = s.query.trim()
    if (text.length < 2) { suggestions = []; return }
    timer = window.setTimeout(() => get<string[]>(`/api/suggest?q=${q(text)}`).then(r => { if (s.query.trim() === text) suggestions = r.slice(0, 8) }).catch(() => {}), 200)
  }

  async function submit(text = s.query, filter = s.filter) {
    text = text.trim()
    if (!text) return
    clearTimeout(timer)
    suggestions = []
    s.query = text
    s.filter = filter
    // Un lien de playlist collé dans la recherche s'ouvre directement.
    if (/^https?:\/\/\S+$/.test(text) && /[?&]list=|\/sets\/|\/album\/|\/playlist\//.test(text)) return openRemote(text)
    ;(document.activeElement as HTMLElement | null)?.blur()
    const mine = ++run
    s.loading = true
    const r = await attempt(() => get<{ tracks: Track[]; playlists: Remote[] }>(`/api/search?q=${q(text)}&filter=${filter}`))
    if (mine !== run) return
    s.loading = false
    if (!r) return
    s.tracks = r.tracks
    s.playlists = r.playlists
    s.done = text
    addSearch(text)
  }

  async function voice() {
    listening = true
    const heard = await attempt(listen)
    listening = false
    if (heard) { toast(`« ${heard} »`); submit(heard) }
  }
</script>

<div class="screen">
  <form class="row" style="padding: calc(12px + env(safe-area-inset-top)) var(--gutter) 8px" onsubmit={e => { e.preventDefault(); submit() }}>
    <span class="grow" style="position: relative">
      <input class="field" type="search" enterkeyhint="search" placeholder="Titre, artiste, album ou lien de playlist" bind:value={s.query}
        oninput={typed} onfocus={() => { focused = true }} onblur={() => setTimeout(() => { focused = false }, 150)} />
    </span>
    {#if voiceAvailable}
      <button type="button" class="icon-btn tonal" aria-label="Dicter la recherche" disabled={listening} onclick={voice}>
        {#if listening}<span class="spinner"></span>{:else}<Icon name="mic" />{/if}
      </button>
    {/if}
  </form>

  {#if focused && suggestions.length > 0}
    {#each suggestions as text}
      <button class="item" onmousedown={e => e.preventDefault()} onclick={() => submit(text)}><Icon name="search" size={20} /><span class="grow ellipsis">{text}</span></button>
    {/each}
  {:else}
    <div class="pills">
      {#each app.filters as f (f.id)}
        <button class="pill-tab" class:on={s.filter === f.id} onclick={() => { s.filter = f.id; if (s.done) submit(s.done, f.id) }}>{f.label}</button>
      {/each}
    </div>
    <div class="bar" class:on={s.loading}></div>

    {#if !s.done && !s.loading}
      {#if app.settings.searches.length > 0}
        <div class="section"><h2 class="grow">Recherches récentes</h2><button class="btn text" onclick={() => saveSetting('searches', [])}>Effacer</button></div>
        <div class="chips">
          {#each app.settings.searches as text}<button class="pill-tab" onclick={() => submit(text)}>{text}</button>{/each}
        </div>
      {:else}
        <div class="message"><span class="big"><Icon name="search" size={48} /></span><p class="muted">Cherche chez tous tes fournisseurs à la fois.</p></div>
      {/if}
    {:else if s.done}
      <button class="card accent" disabled={player.radioLoading} onclick={() => radioForQuery(s.done)}>
        {#if player.radioLoading}<span class="spinner"></span>{:else}<Icon name="radio" />{/if}
        <span class="grow">Lancer une radio « {s.done} »</span>
      </button>
      {#each s.playlists as p (p.url)}
        <button class="track" onclick={() => openRemote(p.url)}>
          <Cover src={p.cover} icon="queue" />
          <span class="grow"><span class="name ellipsis">{p.name}</span><span class="sub muted small ellipsis">{p.author}</span></span>
          <Icon name="right" size={20} />
        </button>
      {/each}
      {#each s.tracks as t, i (t.id)}<TrackRow track={t} onclick={() => playFrom(s.tracks, i)} />{/each}
      {#if !s.loading && s.tracks.length === 0 && s.playlists.length === 0}
        <div class="message"><p class="muted">Rien trouvé pour « {s.done} ».</p></div>
      {/if}
    {/if}
  {/if}
</div>
