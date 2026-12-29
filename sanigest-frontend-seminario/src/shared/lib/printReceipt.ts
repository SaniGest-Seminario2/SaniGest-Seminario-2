/** Anchos de papel de las impresoras térmicas, en milímetros. */
export const PAPER_WIDTHS = [80, 58] as const
export type PaperWidth = (typeof PAPER_WIDTHS)[number]

const PX_PER_MM = 96 / 25.4
/** Papel en blanco al final, para poder cortarlo. */
const TAIL_MM = 6

const pageStyle = (width: PaperWidth, height: number) => `
[data-receipt-print] { position: absolute; top: 0; left: 0; width: ${width}mm; z-index: -1; }
@media print {
  @page { size: ${width}mm ${height}mm; margin: 0; }
  html, body { min-height: 0 !important; height: auto !important; background: #fff !important; }
  body > *:not([data-receipt-print]) { display: none !important; }
}`

/**
 * Imprime solo ese elemento, en una única página del ancho del papel y tan larga como el recibo. Se imprime una copia
 * colgada de `body`: ocultar el resto con `visibility` dejaría su hueco, y la impresora sacaría papel en blanco.
 */
export function printReceipt(el: HTMLElement | null, width: PaperWidth): void {
  if (!el) return
  document.querySelectorAll('[data-receipt-print], style[data-receipt-style]').forEach((old) => old.remove())
  const copy = document.createElement('div')
  copy.setAttribute('data-receipt-print', '')
  copy.setAttribute('aria-hidden', 'true')
  copy.append(el.cloneNode(true))
  const style = document.createElement('style')
  style.setAttribute('data-receipt-style', '')
  style.textContent = pageStyle(width, 100)
  document.head.append(style)
  document.body.append(copy)
  style.textContent = pageStyle(width, Math.ceil(copy.offsetHeight / PX_PER_MM) + TAIL_MM)

  const done = () => {
    copy.remove()
    style.remove()
    window.removeEventListener('afterprint', done)
  }
  window.addEventListener('afterprint', done)
  window.print()
}
