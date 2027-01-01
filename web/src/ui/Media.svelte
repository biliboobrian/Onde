<script lang="ts">
  import Cover from './Cover.svelte'
  let { cover, title, subtitle = '', onclick, stacked = false, round = false, icon = 'note', direct = false }:
    { cover?: string | null; title: string; subtitle?: string; onclick: () => void; stacked?: boolean; round?: boolean; icon?: string; direct?: boolean } = $props()
</script>

<button class="media" class:stacked {onclick}>
  <Cover src={cover} {round} {icon} {direct} />
  <span class="two-lines small" style="font-weight: 600" style:text-align={round ? 'center' : null}>{title}</span>
  {#if subtitle}<span class="muted small ellipsis">{subtitle}</span>{/if}
</button>
