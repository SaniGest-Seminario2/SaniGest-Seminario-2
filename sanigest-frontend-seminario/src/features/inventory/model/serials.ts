import { translator } from '@/shared/i18n'
import { compareQuantities, normalizeQuantity } from '@/shared/lib/quantity'
import type { StockSerial } from '../api/inventoryApi'

const t = translator('inventory')
const server = translator('server')

/** Serial numbers: texts and rules shared by the screens and the mocks. */

export const SERIAL_STATUSES = ['IN_STOCK', 'SOLD', 'RETURNED_TO_SUPPLIER', 'LOST'] as const satisfies readonly StockSerial['status'][]
export const SERIAL_STATUS_LABELS: Readonly<Record<StockSerial['status'], string>> = {
  IN_STOCK: t('serial_IN_STOCK'), SOLD: t('serial_SOLD'), RETURNED_TO_SUPPLIER: t('serial_RETURNED_TO_SUPPLIER'), LOST: t('serial_LOST'),
}
export const SERIAL_STATUS_TONES = { IN_STOCK: 'success', SOLD: 'info', RETURNED_TO_SUPPLIER: 'neutral', LOST: 'danger' } as const

/** The format of `SerialNumbers`: up to 60 characters without accents nor `, ; | ( ) =`. */
export const isSerial = (serial: string) => /^[!-~](?:[ -~]{0,58}[!-~])?$/.test(serial) && !/[,;|()=]/.test(serial)

/** What a scanner sends or a pasted list, one or several: they are stored in capital letters. */
export const parseSerials = (text: string) => text.split(/[\r\n\t,;]+/).map((serial) => serial.trim().toUpperCase()).filter(Boolean)

/** There must be as many as units. */
export function serialsProblem(serials: readonly string[], quantity: string): string | null {
  const units = normalizeQuantity(quantity) ?? quantity
  return units === String(serials.length) ? null : server('serialsMustMatch', { quantity: units })
}

/** The quantity goes with the serials while they match, and it grows with them; one agreed beforehand is not lowered. */
export function quantityWith(quantity: string, before: readonly string[], after: readonly string[]): string {
  const units = normalizeQuantity(quantity)
  const count = String(after.length)
  if (after.length === 0) return quantity
  return units === null || units === String(before.length) || compareQuantities(count, units) > 0 ? count : quantity
}
