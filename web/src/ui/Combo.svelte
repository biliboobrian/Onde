<script lang="ts">
  // Liste à choix avec recherche : on tape quelques lettres, la liste se réduit aux noms qui correspondent.
  interface Option { code: string; name: string }
  let { options, value, label, onpick }: { options: Option[]; value: string; label: string; onpick: (code: string) => void } = $props()

  let open = $state(false)
  let text = $state('')
  let at = $state(0)
  let list = $state<HTMLElement>()
  // Sans accents ni majuscules : « bresil » trouve « Brésil ».
  const fold = (s: string) => s.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase()
  const current = $derived(options.find(o => o.code === value)?.name ?? '')
  const shown = $derived.by(() => {
    const t = fold(text.trim())
    if (!t) return options
    // D'abord les noms qui commencent par la saisie, puis ceux qui la contiennent.
    const starts = options.filter(o => fold(o.name).startsWith(t))
    const rest = options.filter(o => !starts.includes(o) && (fold(o.name).includes(t) || o.code.toLowerCase() === t))
    return [...starts, ...rest]
  })

  $effect(() => {
    if (open) list?.children[at]?.scrollIntoView({ block: 'nearest' })
  })

  function show() { text = ''; at = Math.max(0, options.findIndex(o => o.code === value)); open = true }
  function pick(o: Option | undefined, input?: HTMLInputElement | null) {
    if (o) onpick(o.code)
    open = false
    input?.blur()
  }
  function key(e: KeyboardEvent) {
    const input = e.currentTarget as HTMLInputElement
    if (e.key === 'Escape') { open = false; input.blur(); return }
    if (!open) { if (e.key === 'ArrowDown' || e.key === 'ArrowUp') { e.preventDefault(); show() } return }
    if (e.key === 'ArrowDown') { e.preventDefault(); at = Math.min(at + 1, shown.length - 1) }
    else if (e.key === 'ArrowUp') { e.preventDefault(); at = Math.max(at - 1, 0) }
    else if (e.key === 'Enter') { e.preventDefault(); pick(shown[at], input) }
  }
</script>

<div class="combo">
  <input class="field" type="text" role="combobox" aria-label={label} aria-expanded={open} aria-controls="combo-list" aria-autocomplete="list"
    autocomplete="off" spellcheck="false" placeholder={open ? current : label} value={open ? text : current}
    onfocus={show} onclick={() => { if (!open) show() }} onblur={() => { open = false }} onkeydown={key}
    oninput={e => { text = e.currentTarget.value; at = 0; open = true }} />
  {#if open}
    <ul id="combo-list" role="listbox" bind:this={list}>
      {#each shown as o, i (o.code)}
        <!-- Le champ garde le focus : le choix se fait au clic, sans que la liste se referme avant. -->
        <!-- svelte-ignore a11y_click_events_have_key_events -->
        <li role="option" aria-selected={o.code === value} class={{ at: i === at, on: o.code === value }}
          onpointerdown={e => e.preventDefault()} onpointermove={() => { at = i }}
          onclick={e => pick(o, e.currentTarget.closest('.combo')?.querySelector('input'))}>{o.name}</li>
      {:else}
        <li class="none muted">Aucun pays ne correspond</li>
      {/each}
    </ul>
  {/if}
</div>

<style>
  .combo { position: relative; flex: none; width: 200px; max-width: 50%; }
  .combo .field { height: 44px; padding: 0 18px; text-overflow: ellipsis; }
  ul { position: absolute; right: 0; top: calc(100% + 6px); z-index: 20; width: max(100%, 260px); max-height: min(340px, 50dvh); overflow-y: auto;
    margin: 0; padding: 6px; list-style: none; border-radius: 16px; background: var(--surface); box-shadow: 0 8px 28px rgb(0 0 0 / 0.45); }
  li { display: flex; align-items: center; min-height: 40px; padding: 0 14px; border-radius: 10px; cursor: pointer; }
  li.at { background: var(--surface2); }
  li.on { background: var(--container); color: var(--primary); font-weight: 600; }
  li.none { cursor: default; }
</style>
