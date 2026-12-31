<script lang="ts">
  import Icon from './Icon.svelte'

  /** Boutons de page sous une liste ; rien ne s'affiche tant qu'une seule page suffit. */
  let { page = $bindable(0), count, size }: { page?: number; count: number; size: number } = $props()
  const pages = $derived(Math.max(1, Math.ceil(count / size)))
  // Une suppression peut vider la dernière page : on recule sur celle d'avant.
  $effect(() => { if (page >= pages) page = pages - 1 })
</script>

{#if pages > 1}
  <div class="row" style="justify-content: center; padding-block: 8px">
    <button class="icon-btn" disabled={page === 0} aria-label="Page précédente" onclick={() => { page-- }}><Icon name="back" /></button>
    <span class="muted small">Page {page + 1} sur {pages}</span>
    <button class="icon-btn" disabled={page >= pages - 1} aria-label="Page suivante" onclick={() => { page++ }}><Icon name="right" /></button>
  </div>
{/if}
