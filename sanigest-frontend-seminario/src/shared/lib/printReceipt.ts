/** Paper widths of thermal printers, in millimeters. */
export const PAPER_WIDTHS = [80, 58] as const
export type PaperWidth = (typeof PAPER_WIDTHS)[number]

const PX_PER_MM = 96 / 25.4
/** Blank paper at the end, to be able to cut it. */
const TAIL_MM = 6

const pageStyle = (width: PaperWidth, height: number) => `
[data-receipt-print] { position: absolute; top: 0; left: 0; width: ${width}mm; z-index: -1; }
@media print {
  @page { size: ${width}mm ${height}mm; margin: 0; }
  html, body { min-height: 0 !important; height: auto !important; background: #fff !important; }
  body > *:not([data-receipt-print]) { display: none !important; }
}`

/**
 * Prints only that element, on a single page of the paper's width and as long as the receipt. A copy hung from `body`
 * is printed: hiding the rest with `visibility` would leave its gap, and the printer would feed blank paper.
 */
export function printReceipt(element: HTMLElement | null, width: PaperWidth): void {
  if (!element) return
  document.querySelectorAll('[data-receipt-print], style[data-receipt-style]').forEach((old) => old.remove())
  const copy = document.createElement('div')
  copy.setAttribute('data-receipt-print', '')
  copy.setAttribute('aria-hidden', 'true')
  copy.append(element.cloneNode(true))
  const style = document.createElement('style')
  style.setAttribute('data-receipt-style', '')
  style.textContent = pageStyle(width, 100)
  document.head.append(style)
  document.body.append(copy)
  style.textContent = pageStyle(width, Math.ceil(copy.offsetHeight / PX_PER_MM) + TAIL_MM)

  const cleanUp = () => {
    copy.remove()
    style.remove()
    window.removeEventListener('afterprint', cleanUp)
  }
  window.addEventListener('afterprint', cleanUp)
  window.print()
}
