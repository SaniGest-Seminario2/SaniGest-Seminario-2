/** Marks the element as the only thing that is printed (`[data-printing]` in styles/global.css) while `window.print()` lasts. */
export function printSection(element: HTMLElement | null | undefined): void {
  if (!element) return
  element.setAttribute('data-printing', '')
  const cleanUp = () => { element.removeAttribute('data-printing'); window.removeEventListener('afterprint', cleanUp) }
  window.addEventListener('afterprint', cleanUp)
  window.print()
  // Browsers in which `print()` neither blocks nor emits `afterprint` (and jsdom).
  setTimeout(cleanUp, 1000)
}
