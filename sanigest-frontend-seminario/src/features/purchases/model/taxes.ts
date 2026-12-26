import { z } from 'zod'
import { moneyField } from '@/shared/forms/decimalFields'
import { addMoney, subtractMoney, toCents, type Amounts } from '@/shared/lib/decimal'

/** Lo que pide el 606 de una factura además del ITBIS facturado (`PurchaseTaxes` y `PurchasePolicy` del backend). */
export type PurchaseTaxes = {
  /** Estos tres se suman al total. */
  selectiveTax: string
  otherTaxes: string
  legalTip: string
  /** Parte del ITBIS facturado; juntas no lo superan. El resto se adelanta entero. */
  itbisToCost: string
  itbisProportional: string
}

export const NO_TAXES: PurchaseTaxes = {
  selectiveTax: '0.00', otherTaxes: '0.00', legalTip: '0.00', itbisToCost: '0.00', itbisProportional: '0.00',
}

/** Los que se suman al total, en el orden de sus columnas del 606. */
export const ADDED_TAXES = [
  { name: 'selectiveTax', label: 'Impuesto selectivo', short: 'Selectivo' },
  { name: 'otherTaxes', label: 'Otros impuestos o tasas', short: 'Otros' },
  { name: 'legalTip', label: 'Propina legal', short: 'Propina legal' },
] as const
export const ITBIS_PARTS = [
  { name: 'itbisToCost', label: 'ITBIS llevado al costo', short: 'Llevado al costo' },
  { name: 'itbisProportional', label: 'ITBIS sujeto a proporcionalidad', short: 'Proporcional' },
] as const

export const addedTaxes = (t: PurchaseTaxes) => addMoney(t.selectiveTax, t.otherTaxes, t.legalTip)
export const withTaxes = (amounts: Amounts, t: PurchaseTaxes): Amounts => ({ ...amounts, total: addMoney(amounts.total, addedTaxes(t)) })

/** Qué se hace con el ITBIS de la factura. Con `SPLIT` se escribe cada parte. */
export const ITBIS_USES = ['ADVANCE', 'COST', 'PROPORTIONAL', 'SPLIT'] as const
export type ItbisUse = (typeof ITBIS_USES)[number]
export const ITBIS_USE_LABELS: Readonly<Record<ItbisUse, string>> = {
  ADVANCE: 'Se adelanta completo', COST: 'Va completo al costo', PROPORTIONAL: 'Sujeto a proporcionalidad', SPLIT: 'Se reparte',
}
export const OVER_ITBIS = 'No puede superar el ITBIS facturado'

export type TaxesFormValues = PurchaseTaxes & {
  /** La factura trae alguno de los que se suman al total. Sin marcar, lo escrito no cuenta. */
  added: boolean
  itbisUse: ItbisUse
}

const money = moneyField()
export const taxesShape = z.object({
  added: z.boolean(), selectiveTax: money, otherTaxes: money, legalTip: money,
  itbisUse: z.enum(ITBIS_USES), itbisToCost: money, itbisProportional: money,
})

/** Formulario → importes. Con todo el ITBIS en un solo destino, su importe es el calculado. */
export function taxesOf(v: TaxesFormValues, itbis: string): PurchaseTaxes {
  const { selectiveTax, otherTaxes, legalTip } = v.added ? v : NO_TAXES
  const part = (use: ItbisUse, written: string) => (v.itbisUse === use ? itbis : v.itbisUse === 'SPLIT' ? written : '0.00')
  return { selectiveTax, otherTaxes, legalTip, itbisToCost: part('COST', v.itbisToCost), itbisProportional: part('PROPORTIONAL', v.itbisProportional) }
}

const isZero = (amount: string) => toCents(amount) === 0n
export const hasTaxes = (t: PurchaseTaxes) => Object.values(t).some((amount) => !isZero(amount))

export const itbisExceeded = (t: PurchaseTaxes, itbis: string) => toCents(addMoney(t.itbisToCost, t.itbisProportional)) > toCents(itbis)

/** Lo guardado (o nada) → formulario. */
export function taxesFormValues(taxes: PurchaseTaxes = NO_TAXES, itbis = '0.00'): TaxesFormValues {
  const { itbisToCost, itbisProportional } = taxes
  const all = (amount: string) => toCents(amount) === toCents(itbis)
  return {
    ...taxes,
    added: !isZero(addedTaxes(taxes)),
    itbisUse: isZero(itbisToCost) && isZero(itbisProportional) ? 'ADVANCE' : all(itbisToCost) ? 'COST' : all(itbisProportional) ? 'PROPORTIONAL' : 'SPLIT',
  }
}

/** ITBIS por adelantar, como lo calcula la DGII: el facturado menos el llevado al costo. */
export const advanceOf = (itbis: string, t: PurchaseTaxes) => subtractMoney(itbis, t.itbisToCost)
