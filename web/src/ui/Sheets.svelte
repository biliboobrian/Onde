<script lang="ts">
  import { micHelp, retryMicrophone } from '../lib/voice'
  import { del, isStation, post, q, sourceName, type Track } from '../lib/api'
  import { changesSince } from '../lib/changelog'
  import { go, openArtist, quit, share, ui, type Sheet as SheetState } from '../lib/nav.svelte'
  import { EQ_BANDS, EQ_PRESETS, applyEq, block, enqueue, jumpTo, move, playNext, player, removeAt, setSleep, startRadio } from '../lib/player.svelte'
  import { addToPlaylist, app, attempt, changed, loadState, saveSetting, setOffline, toast, toggleLike } from '../lib/store.svelte'
  import Cover from './Cover.svelte'
  import Icon from './Icon.svelte'
  import Sheet from './Sheet.svelte'
  import Switch from './Switch.svelte'
  import TrackRow from './TrackRow.svelte'

  type Of<K> = Extract<SheetState, { kind: K }>
  const s = $derived(ui.sheet)
  const close = () => { ui.sheet = null }
  /** Referme le menu puis agit. */
  const then = (action: () => void) => () => { close(); action() }

  // --- Nom à saisir ---
  let text = $state('')
  $effect(() => { if (s?.kind === 'name') text = s.value })

  // --- Import ---
  let link = $state('')
  let busy = $state(false)
  async function importLink() {
    busy = true
    const r = await attempt(() => post<{ id: number; songs: number; tracks: number; truncated: boolean }>('/api/import', { text: link }))
    busy = false
    if (!r) return
    link = ''
    toast(r.songs > 0 ? `${r.songs} titres à retrouver : la playlist se remplit en arrière-plan` : `Playlist importée : ${r.tracks} titres`)
    if (r.truncated) toast('La liste était très longue : seul le début a été importé')
    changed()
    go(`playlist/${r.id}`)
  }
  async function importFile(file: File | undefined) {
    if (!file) return
    busy = true
    const r = await attempt(async () => post<{ ids: number[]; songs: number }>('/api/import/csv', { text: await file.text(), fileName: file.name }))
    busy = false
    if (!r) return
    toast(`${r.ids.length > 1 ? `${r.ids.length} playlists créées` : 'Playlist créée'} : ${r.songs} titres à retrouver`)
    changed()
    if (r.ids.length === 1) go(`playlist/${r.ids[0]}`); else { close(); go('bibliotheque') }
  }

  // --- Trajet ---
  let tripName = $state('')
  let tripHours = $state(2)
  let tripStyle = $state(-1)
  async function prepareTrip() {
    const body = { name: tripName.trim() || 'Route', hours: tripHours, ...(tripStyle >= 0 ? { seeds: app.moods[tripStyle].seeds } : {}) }
    close()
    if (await attempt(() => post('/api/trip', body))) {
      toast('Trajet en préparation : la playlist apparaîtra dans la bibliothèque')
      loadState()
    }
  }

  // --- Minuteur ---
  const sleepLeft = $derived.by(() => {
    const sl = player.sleep
    return sl === null ? '' : sl === 'end' ? 'Arrêt à la fin du titre' : `Arrêt vers ${new Date(sl.at).toLocaleTimeString('fr-FR', { hour: '2-digit', minute: '2-digit' })}`
  })

  // --- Égaliseur ---
  function setGain(i: number, value: number) {
    const gains = [...app.settings.eqGains]
    gains[i] = value
    app.settings.eqGains = gains
    applyEq()
  }
  const saveGains = () => saveSetting('eqGains', [...app.settings.eqGains])
  function preset(gains: number[]) { app.settings.eqGains = [...gains]; applyEq(); saveGains() }
  async function toggleEq(on: boolean) { await saveSetting('equalizer', on); applyEq() }

  async function saveQueue(name: string) {
    const r = await attempt(() => post<{ id: number }>('/api/playlists', { name, tracks: player.queue.map(e => e.track).filter(t => !isStation(t.id)) }))
    if (r) { toast('File enregistrée comme playlist'); changed() }
  }
  async function newPlaylist(tracks: Track[]) {
    ui.sheet = { kind: 'name', title: 'Nouvelle playlist', value: '', action: 'Créer', done: async name => {
      if (await attempt(() => post('/api/playlists', { name, tracks }))) { toast('Playlist créée'); changed() }
    } }
  }
  async function removeFromPlaylist(id: number, track: Track) {
    await attempt(() => del(`/api/playlists/${id}/tracks?track=${q(track.id)}`))
    changed()
  }
</script>

{#snippet item(icon: string, label: string, action: () => void, danger = false)}
  <button class="item" onclick={action} style:color={danger ? 'var(--danger)' : null}><Icon name={icon} /><span class="grow">{label}</span></button>
{/snippet}

{#snippet trackMenu(m: Of<'track'>)}
  {@const t = m.track}
  <Sheet>
    <div class="row pad" style="padding-block: 8px 12px">
      <span style="width: 56px; display: flex"><Cover src={t.cover} /></span>
      <span class="grow">
        <span class="ellipsis" style="display: block; font-weight: 700">{t.title}</span>
        <span class="muted small ellipsis" style="display: block">{t.artist} · {sourceName(t.id)}</span>
      </span>
    </div>
    {@render item('playlistAdd', 'Lire juste après', then(() => playNext([t])))}
    {@render item('queue', 'Ajouter à la file d\'attente', then(() => enqueue([t])))}
    {@render item('radio', 'Lancer une radio à partir de ce titre', then(() => startRadio(t)))}
    {@render item('add', 'Ajouter à une playlist', () => { ui.sheet = { kind: 'pick', tracks: [t] } })}
    {@render item('heart', app.liked.has(t.id) ? 'Retirer des favoris' : 'Ajouter aux favoris', then(() => toggleLike(t)))}
    {@render item(t.offline ? 'offline' : 'download', t.offline ? 'Ne plus garder hors-ligne' : 'Garder hors-ligne', then(() => { const on = !t.offline; t.offline = on; setOffline(t, on) }))}
    {@render item('person', `Voir ${t.artist}`, then(() => openArtist(t.artist)))}
    {@render item('share', 'Partager', then(() => share(t)))}
    {#if m.playlist !== undefined}
      {@const id = m.playlist}
      {@render item('trash', 'Retirer de la playlist', then(() => removeFromPlaylist(id, t)))}
    {/if}
    {#if m.queueIndex !== undefined}
      {@const index = m.queueIndex}
      {@render item('close', 'Retirer de la file', then(() => removeAt(index)))}
    {/if}
    {@render item('block', 'Ne plus proposer ce titre', then(() => block(t, false)), true)}
    {@render item('block', `Ne plus proposer ${t.artist}`, then(() => block(t, true)), true)}
  </Sheet>
{/snippet}

{#snippet pick(m: Of<'pick'>)}
  <Sheet title="Ajouter à une playlist">
    {@render item('add', 'Nouvelle playlist', () => newPlaylist(m.tracks))}
    {#each app.playlists.filter(p => p.id !== app.mixId) as p (p.id)}
      <button class="item" onclick={then(() => addToPlaylist(p.id, m.tracks))}>
        <span style="width: 44px; display: flex"><Cover src={p.cover} icon="queue" /></span>
        <span class="grow"><span class="ellipsis" style="display: block">{p.name}</span><span class="muted small">{p.count} titres</span></span>
      </button>
    {/each}
  </Sheet>
{/snippet}

{#snippet nameDialog(m: Of<'name'>)}
  <Sheet title={m.title}>
    <form class="pad" style="display: flex; flex-direction: column; gap: 12px; padding-block: 8px" onsubmit={e => { e.preventDefault(); const v = text.trim(); if (v) { close(); m.done(v) } }}>
      <!-- svelte-ignore a11y_autofocus -->
      <input class="field" bind:value={text} placeholder="Nom" maxlength="200" autofocus />
      <div class="row" style="justify-content: flex-end">
        <button type="button" class="btn text" onclick={close}>Annuler</button>
        <button class="btn" disabled={!text.trim()}>{m.action}</button>
      </div>
    </form>
  </Sheet>
{/snippet}

{#snippet confirm(m: Of<'confirm'>)}
  <Sheet title={m.title}>
    <p class="pad muted">{m.text}</p>
    <div class="row pad" style="justify-content: flex-end; padding-top: 16px">
      <button class="btn text" onclick={close}>Annuler</button>
      <button class="btn" onclick={then(m.done)}>{m.action}</button>
    </div>
  </Sheet>
{/snippet}

{#if s?.kind === 'track'}{@render trackMenu(s)}
{:else if s?.kind === 'pick'}{@render pick(s)}
{:else if s?.kind === 'name'}{@render nameDialog(s)}
{:else if s?.kind === 'confirm'}{@render confirm(s)}
{:else if s?.kind === 'news'}
  <Sheet title={s.since ? 'Onde a été mise à jour' : 'Nouveautés'}>
    {#each changesSince(s.since, !!app.user?.admin) as v}
      <div class="label">Version {v.version}</div>
      {#if v.changes.length}
        <ul class="pad small" style="margin: 0; padding-left: 36px">
          {#each v.changes as c}<li style="padding-block: 2px">{c}</li>{/each}
        </ul>
      {/if}
      {#if v.admin.length}
        <p class="pad muted small" style="margin: 0; padding-block: 6px 0">Administration</p>
        <ul class="pad small" style="margin: 0; padding-left: 36px">
          {#each v.admin as c}<li style="padding-block: 2px">{c}</li>{/each}
        </ul>
      {/if}
    {/each}
    <div class="row pad" style="justify-content: flex-end; padding-top: 16px"><button class="btn" onclick={close}>Fermer</button></div>
  </Sheet>
{:else if s?.kind === 'exit'}
  <Sheet title="Quitter Onde ?">
    <p class="pad muted">La lecture s'arrêtera. Pour garder la musique en fond, passe plutôt par le bouton d'accueil du téléphone.</p>
    <div class="row pad" style="justify-content: flex-end; padding-top: 16px">
      <button class="btn text" data-quit onclick={quit}>Quitter</button>
      <button class="btn" onclick={close}>Rester</button>
    </div>
  </Sheet>
{:else if s?.kind === 'mic'}
  <Sheet title="Autoriser le micro">
    <p class="pad muted">Le micro est bloqué pour Onde, et le navigateur ne repose pas la question tout seul. Pour l'autoriser :</p>
    <ol class="pad small" style="margin: 0; padding-left: 36px">
      {#each micHelp() as step}<li style="padding-block: 2px">{step}</li>{/each}
    </ol>
    <div class="row pad" style="justify-content: flex-end; padding-top: 16px">
      <button class="btn text" onclick={close}>Plus tard</button>
      <button class="btn" onclick={retryMicrophone}>Réessayer</button>
    </div>
  </Sheet>
{:else if s?.kind === 'import'}
  <Sheet title="Importer une playlist">
    <form class="pad" style="display: flex; flex-direction: column; gap: 12px" onsubmit={e => { e.preventDefault(); importLink() }}>
      <p class="muted small">Colle le lien d'une playlist ou d'un album (Deezer, Spotify, YouTube, SoundCloud, Audiomack, Bandcamp ou hearthis.at) : Onde retrouve chaque titre chez tes fournisseurs.</p>
      <input class="field" bind:value={link} placeholder="https://…" inputmode="url" />
      <button class="btn" disabled={busy || !link.trim()}>{busy ? 'Lecture de la liste…' : 'Importer ce lien'}</button>
      <p class="muted small" style="padding-top: 8px">Ou choisis un fichier CSV exporté d'un autre service (une ligne par titre).</p>
      <label class="btn tonal" style:opacity={busy ? 0.4 : 1}>
        <Icon name="share" /> Choisir un fichier CSV
        <input type="file" accept=".csv,text/csv,text/plain" hidden disabled={busy} onchange={e => importFile(e.currentTarget.files?.[0])} />
      </label>
    </form>
  </Sheet>
{:else if s?.kind === 'trip'}
  <Sheet title="Préparer un trajet">
    <div class="pad" style="display: flex; flex-direction: column; gap: 12px">
      <p class="muted small">Onde compose une playlist de la durée du trajet et la garde hors-ligne : elle se télécharge sur cet appareil tant qu'il a du réseau.</p>
      <input class="field" bind:value={tripName} placeholder="Destination (ex. Lyon)" maxlength="60" />
    </div>
    <div class="label">Durée</div>
    <div class="chips">
      {#each [1, 2, 3, 4, 5, 6, 8] as h}
        <button class="pill-tab" class:on={tripHours === h} onclick={() => { tripHours = h }}>{h} h</button>
      {/each}
    </div>
    <div class="label">Style</div>
    <div class="chips">
      <button class="pill-tab" class:on={tripStyle === -1} onclick={() => { tripStyle = -1 }}>Mes goûts</button>
      {#each app.moods as mood, i}
        <button class="pill-tab" class:on={tripStyle === i} onclick={() => { tripStyle = i }}>{mood.name}</button>
      {/each}
    </div>
    <div class="pad" style="padding-top: 16px"><button class="btn wide" disabled={app.preparing} onclick={prepareTrip}><Icon name="route" /> Préparer</button></div>
  </Sheet>
{:else if s?.kind === 'sleep'}
  <Sheet title="Minuteur de sommeil">
    {#if sleepLeft}<p class="pad" style="color: var(--primary); padding-bottom: 8px">{sleepLeft}</p>{/if}
    {#each [15, 30, 45, 60, 90] as minutes}
      {@render item('timer', `Dans ${minutes} minutes`, then(() => { setSleep({ at: Date.now() + minutes * 60_000 }); toast(`La lecture s'arrêtera dans ${minutes} minutes`) }))}
    {/each}
    {@render item('note', 'À la fin du titre en cours', then(() => setSleep('end')))}
    {#if player.sleep}{@render item('close', 'Désactiver le minuteur', then(() => setSleep(null)))}{/if}
  </Sheet>
{:else if s?.kind === 'eq'}
  <Sheet title="Égaliseur">
    <Switch label="Activer l'égaliseur" detail="Désactivé, le son passe tel quel et la lecture en arrière-plan est plus fiable sur mobile" checked={app.settings.equalizer} onchange={toggleEq} />
    <div class="pills">
      {#each EQ_PRESETS as [name, gains]}
        <button class="pill-tab" class:on={gains.every((g, i) => g === app.settings.eqGains[i])} disabled={!app.settings.equalizer} onclick={() => preset(gains)}>{name}</button>
      {/each}
    </div>
    {#each EQ_BANDS as hz, i}
      {@const gain = app.settings.eqGains[i] ?? 0}
      <label class="setting">
        <span class="small" style="width: 64px">{hz >= 1000 ? `${hz / 1000} kHz` : `${hz} Hz`}</span>
        <input type="range" min="-12" max="12" step="1" value={gain} disabled={!app.settings.equalizer} style="--fill: {((gain + 12) / 24) * 100}%"
          oninput={e => setGain(i, Number(e.currentTarget.value))} onchange={saveGains} />
        <span class="small muted" style="width: 52px; text-align: right">{gain > 0 ? '+' : ''}{gain} dB</span>
      </label>
    {/each}
  </Sheet>
{:else if s?.kind === 'queue'}
  <Sheet title={player.radio ?? 'File d\'attente'}>
    <div class="row pad" style="padding-bottom: 8px">
      <span class="muted small grow">{player.queue.length - player.index - 1} titres à venir{player.radioLoading ? ' · recherche…' : ''}</span>
      <button class="btn text" onclick={() => { ui.sheet = { kind: 'name', title: 'Enregistrer la file', value: player.radio ?? '', action: 'Enregistrer', done: saveQueue } }}>Enregistrer</button>
    </div>
    {#each player.queue as entry, i (entry.uid)}
      {#if i >= player.index}
        <div class="row" style="gap: 0">
          <span class="grow"><TrackRow track={entry.track} queueIndex={i} menu={false} onclick={() => jumpTo(i)} /></span>
          {#if i > player.index}
            <button class="icon-btn" aria-label="Monter" disabled={i <= player.index + 1} onclick={() => move(i, i - 1)}><Icon name="up" size={20} /></button>
            <button class="icon-btn" aria-label="Descendre" disabled={i >= player.queue.length - 1} onclick={() => move(i, i + 1)}><Icon name="down" size={20} /></button>
            <button class="icon-btn" aria-label="Retirer de la file" onclick={() => removeAt(i)}><Icon name="close" size={20} /></button>
          {/if}
        </div>
      {/if}
    {/each}
  </Sheet>
{/if}
