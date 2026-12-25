/** Marca el elemento como lo único que se imprime (`[data-printing]` en styles/global.css) mientras dura `window.print()`. */
export function printSection(el: HTMLElement | null | undefined): void {
  if (!el) return
  el.setAttribute('data-printing', '')
  const done = () => { el.removeAttribute('data-printing'); window.removeEventListener('afterprint', done) }
  window.addEventListener('afterprint', done)
  window.print()
  // Navegadores en que `print()` no bloquea ni emite `afterprint` (y jsdom).
  setTimeout(done, 1000)
}
