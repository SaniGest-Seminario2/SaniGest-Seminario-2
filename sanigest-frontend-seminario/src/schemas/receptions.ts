import { z } from 'zod'
import { DATE_IN_FUTURE, DATE_MESSAGE, decimalsMessage } from '@/shared/forms/decimalFields'
import { optionalText } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/lib/businessDate'
import { translator } from '@/shared/i18n'
import { addQuantities, compareQuantities, formatQuantity, normalizeQuantity, quantityScale } from '@/shared/lib/quantity'
import type { CreateReceptionRequest, PurchaseReceptions, ReceptionProduct } from '@/types/purchases'

const t = translator('purchases')

/** Rules of `ReceptionPolicy` and `ReceptionService`, shared by the form and the mock. */

export const RECEPTION_NOTES_MAX = 500
export const QUANTITY_INVALID = t('quantityInvalid')
export const NOTHING_RECEIVED = t('nothingReceived')
export const overPending = (pending: string) => t('overPending', { quantity: formatQuantity(pending) })

export const LOT_REQUIRED = t('lotRequired')
export const LOT_REPEATED = t('lotRepeated')

/**
 * `lot` and `expiresOn` only count in the products controlled by lot, and `serials` in those that have serial numbers: there,
 * what arrived is how many there are, and `quantity` does not count.
 */
export type ReceivedLine = { productId: string; quantity: string; lot: string; expiresOn: string; serials: string[] }
/** How each product is controlled, once it is known. */
export type ControlledProducts = { byLot: ReadonlySet<string>; bySerial: ReadonlySet<string> }
export const NOT_CONTROLLED: ControlledProducts = { byLot: new Set(), bySerial: new Set() }
const quantityOf = (line: ReceivedLine, { bySerial }: ControlledProducts) => (bySerial.has(line.productId) ? String(line.serials.length) : line.quantity)
export type ReceptionFormValues = {
  receptionDate: string
  /** Of each pending product, one line, or one for each lot that arrived. Quantity empty or 0: it did not arrive. */
  lines: ReceivedLine[]
  notes: string
}

/**
 * What is pending may have more decimals than the current settings (if they changed): those are accepted.
 *
 * @param controlled the products controlled by lot or by serial number
 */
export const receptionSchema = (
  pending: readonly ReceptionProduct[], quantityDecimals: number, today: string, controlled: ControlledProducts = NOT_CONTROLLED,
) => z.object({
  receptionDate: z.string(),
  lines: z.array(z.object({ productId: z.string(), quantity: z.string(), lot: z.string().trim(), expiresOn: z.string(), serials: z.array(z.string()) })),
  notes: optionalText(RECEPTION_NOTES_MAX),
}).superRefine((values, context) => {
  const addProblem = (path: (string | number)[], message: string) => context.addIssue({ code: 'custom', path, message })
  if (!isIsoDate(values.receptionDate)) addProblem(['receptionDate'], DATE_MESSAGE)
  else if (values.receptionDate > today) addProblem(['receptionDate'], DATE_IN_FUTURE)

  let received = false
  let valid = true
  const totals = new Map<string, string>()
  const lots = new Set<string>()
  values.lines.forEach((line, index) => {
    const product = pending.find((product) => product.productId === line.productId)
    if (!product) return
    const text = quantityOf(line, controlled).trim()
    const value = text === '' ? '0' : normalizeQuantity(text)
    const decimals = Math.max(quantityDecimals, quantityScale(product.pending))
    const total = value === null ? '0' : addQuantities(totals.get(line.productId) ?? '0', value)
    totals.set(line.productId, total)
    const problem = value === null ? QUANTITY_INVALID
      : quantityScale(value) > decimals ? decimalsMessage(decimals)
        : compareQuantities(total, product.pending) > 0 ? overPending(product.pending) : null
    if (problem) {
      valid = false
      addProblem(['lines', index, 'quantity'], problem)
    } else if (value !== '0') received = true
    if (value === '0' || !controlled.byLot.has(line.productId)) return
    const key = JSON.stringify([line.productId, line.lot])
    if (line.lot === '') addProblem(['lines', index, 'lot'], LOT_REQUIRED)
    else if (lots.has(key)) addProblem(['lines', index, 'lot'], LOT_REPEATED)
    lots.add(key)
  })
  if (valid && !received) addProblem(['lines', 0, 'quantity'], NOTHING_RECEIVED)
})

export const pendingProducts = (data: PurchaseReceptions) => data.products.filter((product) => product.pending !== '0')

export const receivedLine = (productId: string, quantity = ''): ReceivedLine => ({ productId, quantity, lot: '', expiresOn: '', serials: [] })

/** Everything pending is proposed: the usual case is that the delivery comes complete. */
export const receptionDefaults = (pending: readonly ReceptionProduct[], today: string): ReceptionFormValues => ({
  receptionDate: today, lines: pending.map((product) => receivedLine(product.productId, product.pending)), notes: '',
})

/** The lines that arrived, with their position in the form. */
export const arrivedLines = (lines: readonly ReceivedLine[], controlled: ControlledProducts) => lines.flatMap((line, index) => {
  const quantity = normalizeQuantity(quantityOf(line, controlled))
  return quantity === null || quantity === '0' ? [] : [{ ...line, quantity, index }]
})

/** Validated form → body of the `POST`: only what arrived. */
export function toReceptionRequest(values: ReceptionFormValues, purchaseVersion: number, controlled: ControlledProducts): CreateReceptionRequest {
  return {
    receptionDate: values.receptionDate, notes: values.notes || null, purchaseVersion,
    lines: arrivedLines(values.lines, controlled).map(({ productId, quantity, lot, expiresOn, serials }) => ({
      productId, quantity, ...(controlled.byLot.has(productId) && { lot, ...(expiresOn && { expiresOn }) }),
      ...(controlled.bySerial.has(productId) && { serials }),
    })),
  }
}
