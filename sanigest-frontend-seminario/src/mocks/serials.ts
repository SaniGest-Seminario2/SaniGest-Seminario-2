import type { StockSerial } from '@/types/inventory'
import { isSerial, serialsProblem } from '@/services/inventory/serials'
import { translator } from '@/shared/i18n'

/** Simulated serial numbers, with the server's rules. Their quantities belong to the products mock. */

const server = translator('server')
const rows = new Map<number, StockSerial[]>()

export type SerializedProduct = Pick<StockSerial, 'productId' | 'productName' | 'sku'>

export const resetSerialsMock = () => rows.clear()
export const serialsOf = (companyId: number) => rows.get(companyId) ?? []
export const serialOf = (companyId: number, productId: string, serial: string) =>
  serialsOf(companyId).find((knownSerial) => knownSerial.productId === productId && knownSerial.serial === serial)
export const isInStock = (companyId: number, productId: string, serial: string, warehouseId?: string) => {
  const found = serialOf(companyId, productId, serial)
  return found?.status === 'IN_STOCK' && (warehouseId === undefined || found.warehouseId === warehouseId)
}

const NOWHERE = {
  status: 'LOST', warehouseId: null, purchaseId: null, purchaseNumber: null, saleId: null, saleNumber: null, customerId: null, warrantyUntil: null,
} as const satisfies Partial<StockSerial>

/** What is not said about each one stays as it was, except for the sale: only the last one counts. */
export function saveSerials(companyId: number, product: SerializedProduct, serials: readonly string[], changes: Partial<StockSerial>): void {
  const saved = serials.map((serial): StockSerial => {
    const { purchaseId, purchaseNumber } = serialOf(companyId, product.productId, serial) ?? NOWHERE
    return { ...NOWHERE, ...product, serial, purchaseId, purchaseNumber, ...changes }
  })
  rows.set(companyId, [...serialsOf(companyId).filter((serial) => serial.productId !== product.productId || !serials.includes(serial.serial)), ...saved])
}

/** Error of the serial numbers of a line, or null. `unusable`: that of one that cannot be used there. */
export function serialsError(serials: readonly string[] | undefined, quantity: string, serialized: boolean, unusable: (serial: string) => string | null): string | null {
  if (!serialized) return serials?.length ? server('serialNotTracked') : null
  const list = serials ?? []
  if (list.some((serial) => !isSerial(serial))) return server('invalidSerial')
  const repeated = list.find((serial, index) => list.indexOf(serial) !== index)
  if (repeated) return server('serialRepeated', { serial: repeated })
  return serialsProblem(list, quantity) ?? list.map(unusable).find((problem) => problem !== null) ?? null
}
export const notAvailable = (serial: string) => server('serialNotAvailable', { serial })
export const alreadyInStock = (serial: string) => server('serialAlreadyInStock', { serial })
export const notInDocument = (serial: string) => server('serialNotInDocument', { serial })
