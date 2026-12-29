import { z } from 'zod'
import { DATE_IN_FUTURE, DATE_MESSAGE, decimalsMessage } from '@/shared/forms/decimalFields'
import { optionalText } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/hooks/useListQueryParams'
import { translator } from '@/shared/i18n'
import { compareQuantities, formatQuantity, normalizeQuantity, quantityScale } from '@/shared/lib/quantity'
import type { CreateReceptionRequest, PurchaseReceptions, ReceptionProduct } from './types'

const t = translator('purchases')

/** Reglas de `ReceptionPolicy` y `ReceptionService`, compartidas por el formulario y el mock. */

export const RECEPTION_NOTES_MAX = 500
export const QUANTITY_INVALID = t('quantityInvalid')
export const NOTHING_RECEIVED = t('nothingReceived')
export const overPending = (pending: string) => t('overPending', { quantity: formatQuantity(pending) })

export type ReceptionFormValues = {
  receptionDate: string
  /** Una por producto pendiente, en el mismo orden. Vacía o 0: no llegó. */
  quantities: { value: string }[]
  notes: string
}

/** Lo pendiente puede tener más decimales que la configuración actual (si cambió): esos se admiten. */
export const receptionSchema = (pending: readonly ReceptionProduct[], quantityDecimals: number, today: string) => z.object({
  receptionDate: z.string(),
  quantities: z.array(z.object({ value: z.string() })),
  notes: optionalText(RECEPTION_NOTES_MAX),
}).superRefine((v, ctx) => {
  const fail = (path: (string | number)[], message: string) => ctx.addIssue({ code: 'custom', path, message })
  if (!isIsoDate(v.receptionDate)) fail(['receptionDate'], DATE_MESSAGE)
  else if (v.receptionDate > today) fail(['receptionDate'], DATE_IN_FUTURE)

  let received = false
  let valid = true
  pending.forEach((product, i) => {
    const text = v.quantities[i]?.value.trim() ?? ''
    const value = text === '' ? '0' : normalizeQuantity(text)
    const decimals = Math.max(quantityDecimals, quantityScale(product.pending))
    const problem = value === null ? QUANTITY_INVALID
      : quantityScale(value) > decimals ? decimalsMessage(decimals)
        : compareQuantities(value, product.pending) > 0 ? overPending(product.pending) : null
    if (problem) {
      valid = false
      fail(['quantities', i, 'value'], problem)
    } else if (value !== '0') received = true
  })
  if (valid && !received) fail(['quantities', 0, 'value'], NOTHING_RECEIVED)
})

export const pendingProducts = (data: PurchaseReceptions) => data.products.filter((p) => p.pending !== '0')

/** Se propone todo lo pendiente: lo habitual es que la entrega venga completa. */
export const receptionDefaults = (pending: readonly ReceptionProduct[], today: string): ReceptionFormValues => ({
  receptionDate: today, quantities: pending.map((p) => ({ value: p.pending })), notes: '',
})

/** Formulario validado → cuerpo del `POST`: solo los productos que llegaron. */
export function toReceptionRequest(
  values: ReceptionFormValues, pending: readonly ReceptionProduct[], purchaseVersion: number,
): CreateReceptionRequest {
  return {
    receptionDate: values.receptionDate, notes: values.notes || null, purchaseVersion,
    lines: pending.flatMap(({ productId }, i) => {
      const quantity = normalizeQuantity(values.quantities[i].value)
      return quantity === null || quantity === '0' ? [] : [{ productId, quantity }]
    }),
  }
}
