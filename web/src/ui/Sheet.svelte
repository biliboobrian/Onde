<script lang="ts">
  import type { Snippet } from 'svelte'
  import { ui } from '../lib/nav.svelte'
  let { title = '', children }: { title?: string; children: Snippet } = $props()
  const close = () => { ui.sheet = null }
</script>

<svelte:window onkeydown={e => { if (e.key === 'Escape') close() }} />
<div class="backdrop" role="presentation" onclick={e => { if (e.target === e.currentTarget) close() }}>
  <div class="sheet" role="dialog" aria-modal="true" aria-label={title || 'Actions'}>
    {#if title}<h2>{title}</h2>{/if}
    {@render children()}
  </div>
</div>
