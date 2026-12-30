/** Marks the element as the only thing that is printed (`[data-printing]` in styles/global.css) while `window.print()` lasts. */
export function printSection(el: HTMLElement | null | undefined): void {
  if (!el) return
  el.setAttribute('data-printing', '')
  const done = () => { el.removeAttribute('data-printing'); window.removeEventListener('afterprint', done) }
  window.addEventListener('afterprint', done)
  window.print()
  // Browsers in which `print()` neither blocks nor emits `afterprint` (and jsdom).
  setTimeout(done, 1000)
}
