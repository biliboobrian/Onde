<script lang="ts">
  import { get, q, type Station } from '../lib/api'
  import { currentStation, hlsOk, player, playStation, secureOnly } from '../lib/player.svelte'
  import { app, toggleStation } from '../lib/store.svelte'
  import Combo from '../ui/Combo.svelte'
  import Cover from '../ui/Cover.svelte'
  import Icon from '../ui/Icon.svelte'

  // Les mêmes pays que dans l'app Android (STATION_COUNTRIES) ; la recherche, elle, couvre tout l'annuaire.
  const CODES = ('FR BE CH LU MC CA US GB IE DE AT NL ES PT IT GR DK SE NO FI IS PL CZ SK HU RO BG HR RS SI BA UA RU EE LV LT TR IL LB '
    + 'MA DZ TN EG SN CI CM ML BF CD MG RE GP MQ HT ZA NG GH KE ET BR AR CL CO MX PE UY VE CU DO JM AU NZ JP KR CN TW HK IN PK ID TH VN PH SG MY AE SA IR '
    + 'EC GT UG BO KW PY HN NP MD SV CR PA LK AL CY AF PR NI MK ZM KZ AO TZ BY MW XK ME AZ GE TT BD IQ SY SR MT MZ CW JO ZW AW NA MO CV QA BJ BH AD BB OM TG KH GY BS AM UM SD MU MM FJ DM YE RW BI MN KG GD VA LY LC UZ PS GU FO '
    + 'AS NC KY BQ BM VC TL GN BZ KP IM VI LR AQ KM GF BW AG SM PF GL GI CG AI TJ SC LI CF YT VG SL MV LA KN GW GA FK ER VU TM TD SX SO NE LS JE GG BN TO TF SS SH PM PG IO GQ GM CX BT WS WF TC ST PW NU MS MR MP MH MF KI FM CK CC').split(' ')
  const code = (value: string | null | undefined) => (/^[A-Za-z]{2}$/.test(value ?? '') ? value!.toUpperCase() : null)
  const names = new Intl.DisplayNames(['fr'], { type: 'region' })
  // Le pays choisi est propre à cet appareil ; à défaut, celui de la langue du navigateur.
  const first = code(localStorage.getItem('stationCountry')) ?? code(navigator.language.split('-')[1]) ?? 'FR'
  let country = $state(first)
  const countries = [...new Set([...CODES, first])].map(c => ({ code: c, name: names.of(c) ?? c })).sort((a, b) => a.name.localeCompare(b.name, 'fr'))

  let text = $state('')
  let found = $state<Station[] | null>(null)
  let error = $state('')
  let tries = $state(0)
  const query = $derived(text.trim())
  const now = $derived(currentStation())
  $effect(() => {
    const wanted = query ? `q=${q(query)}` : `country=${country}`
    tries
    found = null
    error = ''
    let stale = false
    // Laisse finir la frappe avant d'interroger l'annuaire.
    const timer = setTimeout(() => {
      get<Station[]>(`/api/stations?${wanted}&secure=${secureOnly ? 1 : 0}&hls=${hlsOk ? 1 : 0}`)
        .then(r => { if (!stale) found = r }).catch(e => { if (!stale) error = e.message })
    }, query ? 400 : 0)
    return () => { stale = true; clearTimeout(timer) }
  })
  function pick(value: string) { country = value; localStorage.setItem('stationCountry', value) }
</script>

{#snippet row(s: Station)}
  {@const saved = app.settings.stations.some(x => x.id === s.id)}
  <div class="track" class:active={now?.id === s.id}>
    <button class="row grow" onclick={() => playStation(s)}>
      <Cover src={s.logo} icon="radio" direct playing={now?.id === s.id ? player.playing : undefined} />
      <span class="grow">
        <span class="name ellipsis">{s.name}</span>
        {#if s.detail}<span class="sub muted small ellipsis">{s.detail}</span>{/if}
      </span>
    </button>
    <button class="icon-btn" aria-label={saved ? 'Retirer de mes stations' : 'Ajouter à mes stations'} aria-pressed={saved}
      style:color={saved ? 'var(--primary)' : null} onclick={() => toggleStation(s)}><Icon name="heart" filled={saved} /></button>
  </div>
{/snippet}

<div class="screen">
  <div class="title-bar">
    <button class="icon-btn" aria-label="Retour" onclick={() => history.back()}><Icon name="back" /></button>
    <h1 class="ellipsis">Radios en direct</h1>
  </div>
  <div class="pad" style="padding-block: 8px"><input class="field" type="search" placeholder="Chercher une station" aria-label="Chercher une station" bind:value={text} /></div>

  {#if !query && app.settings.stations.length > 0}
    <div class="label">Mes stations</div>
    {#each app.settings.stations as s (s.id)}{@render row(s)}{/each}
  {/if}
  {#if !query}
    <div class="section">
      <h2 class="grow">Les plus écoutées</h2>
      <Combo options={countries} value={country} label="Pays" onpick={pick} />
    </div>
  {/if}
  {#if error}
    <div class="message"><span class="big"><Icon name="offline" size={48} /></span><h2>Annuaire indisponible</h2><p class="muted">{error}</p>
      <button class="btn" style="margin-top: 12px" onclick={() => { tries++ }}>Réessayer</button></div>
  {:else if found === null}
    <span class="spinner center" style="display: block"></span>
  {:else if found.length === 0}
    <div class="message"><span class="big"><Icon name="radio" size={48} /></span><h2>Aucune station</h2>
      <p class="muted">{query ? `Rien ne correspond à « ${query} ».` : 'L\'annuaire ne propose rien pour ce pays.'}</p></div>
  {:else}
    {#each found as s (s.id)}{@render row(s)}{/each}
  {/if}
</div>
