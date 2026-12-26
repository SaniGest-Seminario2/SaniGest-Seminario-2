import { COST_TYPE_LABELS } from '@/features/purchases/model/types'
import type { WithholdingConcept } from '@/features/shared-ledger/model/withholding'
import { addMonths } from './monthClosing'

/** Formato 606 de un mes (docs/tax-report-606.md del backend). Los códigos son los de la DGII. */
export type Row606 = {
  /** Compra del mes, nota del mes, o comprobante de otro mes que se reenvía por lo retenido al pagarlo. */
  kind: 'PURCHASE' | 'NOTE' | 'WITHHOLDING'
  purchaseId: string
  /** De la compra o de la nota. */
  number: string
  supplierId: string
  supplierName: string
  taxId: string | null
  costType: string
  ncf: string
  modifiedNcf: string | null
  documentDate: string
  paidOn: string | null
  services: string
  goods: string
  itbis: string
  itbisWithheld: string
  isrType: string | null
  isrWithheld: string
  paymentForm: string
  problems: Problem606[]
}
export type Problem606 = 'TAX_ID' | 'NCF' | 'AMOUNT' | 'DUPLICATED'
export type Excluded606 = {
  purchaseId: string
  number: string
  supplierName: string
  documentDate: string
  total: string
  reason: 'WITHOUT_NCF' | 'CONSUMER'
}
export type Withheld606 = { concept: WithholdingConcept; rate: string; base: string; amount: string }
export type Report606 = {
  month: string
  /** De la empresa; `null` si le falta o no es válido. */
  taxId: string | null
  rows: Row606[]
  totals: { invoiced: string; itbis: string; itbisWithheld: string; isrWithheld: string }
  excluded: Excluded606[]
  drafts: number
  withheld: Withheld606[]
}
export type File606 = { fileName: string; content: string; records: number }
export type Params606 = { companyId: number; month: string }

export const PROBLEM_LABELS: Readonly<Record<Problem606, string>> = {
  TAX_ID: 'El proveedor no tiene RNC o cédula', NCF: 'El NCF no es de una serie válida para el 606',
  AMOUNT: 'El importe es cero', DUPLICATED: 'El NCF está repetido',
}
export const REASON_LABELS: Readonly<Record<Excluded606['reason'], string>> = {
  WITHOUT_NCF: 'No tiene NCF', CONSUMER: 'Es una factura de consumo',
}
const PAYMENT_FORMS: Readonly<Record<string, string>> = {
  '01': 'Efectivo', '02': 'Cheque o transferencia', '03': 'Tarjeta', '04': 'Compra a crédito', '05': 'Permuta',
  '06': 'Nota de crédito', '07': 'Mixto',
}
/** `COST_TYPE_LABELS` ya empieza por el código. */
const COST_TYPES = new Map(Object.values(COST_TYPE_LABELS).map((label) => [label.slice(0, 2), label]))

export const paymentFormLabel = (code: string) => PAYMENT_FORMS[code] ?? code
export const costTypeLabel = (code: string) => COST_TYPES.get(code) ?? code

const OFFERED = 24
/** Del mes en curso hacia atrás. */
export const offeredMonths = (today: string): string[] =>
  Array.from({ length: OFFERED }, (_, i) => addMonths(today.slice(0, 7), -i))
/** Se declara el mes anterior. */
export const defaultMonth = (today: string): string => addMonths(today.slice(0, 7), -1)
/** El 606 se envía a más tardar el 15 del mes siguiente (Norma 07-2018). */
export const dueDate606 = (month: string): string => `${addMonths(month, 1)}-15`
