<script lang="ts">
  import { coverUrl } from '../lib/api'
  import Icon from './Icon.svelte'
  let { src, icon = 'note', round = false, playing = undefined }: { src?: string | null; icon?: string; round?: boolean; playing?: boolean } = $props()
  let failed = $state('')
  // Les vignettes 4:3 de YouTube ont des bandes noires : on zoome pour ne garder que l'image.
  const zoom = $derived(/ytimg\.com\/vi.*\/(hq|sd)default/.test(src ?? ''))
</script>

<span class="cover" style:border-radius={round ? '50%' : null}>
  {#if src && failed !== src}
    <img src={coverUrl(src)} alt="" loading="lazy" class:zoom onerror={() => { failed = src ?? '' }} />
  {:else}
    <Icon name={icon} />
  {/if}
  {#if playing !== undefined}
    <span class="veil"><span class="bars" class:still={!playing}><i></i><i></i><i></i></span></span>
  {/if}
</span>
