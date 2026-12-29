import { translator } from '@/shared/i18n'
import { addQuantities, compareQuantities, formatQuantity, normalizeQuantity } from '@/shared/lib/quantity'

const t = translator('invoices')

/**
 * Existencias de los productos de las líneas: `null` si el artículo no las controla (servicios o productos sin
 * inventario), y entonces no se limita. Ausente = aún no se conocen.
 */
export type StockByProduct = Readonly<Record<string, string | null>>

/** Mismo texto que Billing Service (`InvoiceFacade.INSUFFICIENT_STOCK`). */
export const insufficientStock = (available: string) => t('insufficientStock', { available: formatQuantity(available) })
export const availableHint = (available: string) => t('available', { available: formatQuantity(available) })

/** Suma de lo pedido por producto, con todas sus líneas. Las cantidades no válidas no cuentan (las marca el esquema). */
export function requestedByProduct(lines: readonly { productId: string; quantity: string }[]): Map<string, string> {
  const result = new Map<string, string>()
  for (const line of lines) {
    const quantity = normalizeQuantity(line.quantity ?? '')
    if (!line.productId || quantity === null) continue
    result.set(line.productId, addQuantities(result.get(line.productId) ?? '0', quantity))
  }
  return result
}

/**
 * Índices de las líneas cuyo producto no alcanza para emitir, con las existencias disponibles. Como en el servidor, se
 * marca cada línea del producto. Un producto cuyas existencias aún no se conocen no se marca: el servidor decide.
 */
export function linesOverStock(lines: readonly { productId: string; quantity: string }[], stocks: StockByProduct) {
  const requested = requestedByProduct(lines)
  const over: { index: number; available: string }[] = []
  lines.forEach((line, index) => {
    const available = stocks[line.productId]
    const total = requested.get(line.productId)
    if (available == null || total === undefined) return
    if (compareQuantities(total, normalizeQuantity(available) ?? '0') > 0) over.push({ index, available })
  })
  return over
}
