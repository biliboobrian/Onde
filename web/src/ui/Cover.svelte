<script lang="ts">
  import { coverUrl, logoUrl } from '../lib/api'
  import Icon from './Icon.svelte'
  /** `direct` : logo d'une station, chargé sans passer par le serveur. */
  let { src, icon = 'note', round = false, playing = undefined, direct = false }: { src?: string | null; icon?: string; round?: boolean; playing?: boolean; direct?: boolean } = $props()
  const url = $derived(direct ? logoUrl(src) : coverUrl(src))
  let failed = $state('')
  // Les vignettes 4:3 de YouTube ont des bandes noires : on zoome pour ne garder que l'image.
  const zoom = $derived(/ytimg\.com\/vi.*\/(hq|sd)default/.test(src ?? ''))
</script>

<span class="cover" style:border-radius={round ? '50%' : null}>
  {#if url && failed !== src}
    <img src={url} alt="" loading="lazy" referrerpolicy="no-referrer" class:zoom onerror={() => { failed = src ?? '' }} />
  {:else}
    <Icon name={icon} />
  {/if}
  {#if playing !== undefined}
    <span class="veil"><span class="bars" class:still={!playing}><i></i><i></i><i></i></span></span>
  {/if}
</span>
