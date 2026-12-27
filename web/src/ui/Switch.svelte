<script lang="ts">
  let { label, detail = '', checked, onchange, disabled = false }:
    { label: string; detail?: string; checked: boolean; onchange: (value: boolean) => void; disabled?: boolean } = $props()
</script>

<button class="setting" role="switch" aria-checked={checked} {disabled} onclick={() => onchange(!checked)}>
  <span class="grow">
    <span style="display: block">{label}</span>
    {#if detail}<span class="muted small" style="display: block">{detail}</span>{/if}
  </span>
  <span class="switch" class:on={checked}></span>
</button>
