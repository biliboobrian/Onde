// Défilement à la souris des rangées horizontales : on tire comme avec le doigt.
const ROWS = '.shelf, .pills, .pages'
const SLACK = 5

export function watchDrag() {
  let row: HTMLElement | null = null
  let startX = 0
  let startScroll = 0
  let moved = false

  const move = (e: PointerEvent) => {
    if (!row) return
    const dx = e.clientX - startX
    if (!moved) {
      if (Math.abs(dx) < SLACK) return
      moved = true
      row.style.scrollSnapType = 'none'
      row.style.cursor = 'grabbing'
      row.style.userSelect = 'none'
    }
    row.scrollLeft = startScroll - dx
  }

  const end = () => {
    window.removeEventListener('pointermove', move)
    window.removeEventListener('pointerup', end)
    window.removeEventListener('pointercancel', end)
    if (!row) return
    const el = row
    row = null
    if (!moved) return
    el.style.cursor = ''
    el.style.userSelect = ''
    el.style.scrollSnapType = ''
    // Le relâchement ne doit pas ouvrir la pochette sous le pointeur.
    const block = (e: MouseEvent) => { e.stopPropagation(); e.preventDefault() }
    window.addEventListener('click', block, { capture: true, once: true })
    setTimeout(() => window.removeEventListener('click', block, { capture: true }), 0)
  }

  document.addEventListener('pointerdown', e => {
    if (e.pointerType !== 'mouse' || e.button !== 0) return
    const el = (e.target as Element | null)?.closest<HTMLElement>(ROWS)
    if (!el || el.scrollWidth <= el.clientWidth) return
    if ((e.target as Element).closest('input, select, textarea')) return
    row = el
    startX = e.clientX
    startScroll = el.scrollLeft
    moved = false
    window.addEventListener('pointermove', move)
    window.addEventListener('pointerup', end)
    window.addEventListener('pointercancel', end)
  })

  // Sans cela, le navigateur emporte l'image ou le lien au lieu de faire défiler.
  document.addEventListener('dragstart', e => {
    if ((e.target as Element | null)?.closest?.(ROWS)) e.preventDefault()
  })
}
