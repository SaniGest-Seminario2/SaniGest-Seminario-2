import { z } from 'zod'
import {
  addedTaxesFormValues, addedTaxesOf, addedTaxesShape, NO_ADDED_TAXES, type AddedTaxes, type AddedTaxesFormValues,
} from '@/features/shared-ledger/model/addedTaxes'
import { moneyField } from '@/shared/forms/decimalFields'
import { addMoney, subtractMoney, toCents } from '@/shared/lib/decimal'

/** Lo que pide el 606 de una factura además del ITBIS facturado (`PurchaseTaxes` y `PurchasePolicy` del backend). */
export type PurchaseTaxes = AddedTaxes & {
  /** Parte del ITBIS facturado; juntas no lo superan. El resto se adelanta entero. */
  itbisToCost: string
  itbisProportional: string
}

export const NO_TAXES: PurchaseTaxes = { ...NO_ADDED_TAXES, itbisToCost: '0.00', itbisProportional: '0.00' }

export const ITBIS_PARTS = [
  { name: 'itbisToCost', label: 'ITBIS llevado al costo', short: 'Llevado al costo' },
  { name: 'itbisProportional', label: 'ITBIS sujeto a proporcionalidad', short: 'Proporcional' },
] as const

/** Qué se hace con el ITBIS de la factura. Con `SPLIT` se escribe cada parte. */
export const ITBIS_USES = ['ADVANCE', 'COST', 'PROPORTIONAL', 'SPLIT'] as const
export type ItbisUse = (typeof ITBIS_USES)[number]
export const ITBIS_USE_LABELS: Readonly<Record<ItbisUse, string>> = {
  ADVANCE: 'Se adelanta completo', COST: 'Va completo al costo', PROPORTIONAL: 'Sujeto a proporcionalidad', SPLIT: 'Se reparte',
}
export const OVER_ITBIS = 'No puede superar el ITBIS facturado'

export type TaxesFormValues = PurchaseTaxes & AddedTaxesFormValues & {
  itbisUse: ItbisUse
}

const money = moneyField()
export const taxesShape = z.object({
  ...addedTaxesShape,
  itbisUse: z.enum(ITBIS_USES), itbisToCost: money, itbisProportional: money,
})

/** Formulario → importes. Con todo el ITBIS en un solo destino, su importe es el calculado. */
export function taxesOf(v: TaxesFormValues, itbis: string): PurchaseTaxes {
  const part = (use: ItbisUse, written: string) => (v.itbisUse === use ? itbis : v.itbisUse === 'SPLIT' ? written : '0.00')
  return { ...addedTaxesOf(v), itbisToCost: part('COST', v.itbisToCost), itbisProportional: part('PROPORTIONAL', v.itbisProportional) }
}

const isZero = (amount: string) => toCents(amount) === 0n
export const hasTaxes = (t: PurchaseTaxes) => Object.values(t).some((amount) => !isZero(amount))

export const itbisExceeded = (t: PurchaseTaxes, itbis: string) => toCents(addMoney(t.itbisToCost, t.itbisProportional)) > toCents(itbis)

/** Lo guardado (o nada) → formulario. */
export function taxesFormValues(taxes: PurchaseTaxes = NO_TAXES, itbis = '0.00'): TaxesFormValues {
  const { itbisToCost, itbisProportional, selectiveTax, otherTaxes, legalTip } = taxes
  const all = (amount: string) => toCents(amount) === toCents(itbis)
  return {
    itbisToCost, itbisProportional, ...addedTaxesFormValues({ selectiveTax, otherTaxes, legalTip }),
    itbisUse: isZero(itbisToCost) && isZero(itbisProportional) ? 'ADVANCE' : all(itbisToCost) ? 'COST' : all(itbisProportional) ? 'PROPORTIONAL' : 'SPLIT',
  }
}

/** ITBIS por adelantar, como lo calcula la DGII: el facturado menos el llevado al costo. */
export const advanceOf = (itbis: string, t: PurchaseTaxes) => subtractMoney(itbis, t.itbisToCost)
