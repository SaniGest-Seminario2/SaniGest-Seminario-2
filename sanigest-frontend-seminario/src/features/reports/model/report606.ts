import { COST_TYPE_LABELS } from '@/features/purchases/model/types'
import type { PurchaseTaxes } from '@/features/purchases/model/taxes'
import type { WithholdingConcept } from '@/features/shared-ledger/model/withholding'
import { translator } from '@/shared/i18n'

const t = translator('reports')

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
  /** En una nota, solo su ITBIS, repartido como el de la factura. */
  taxes: PurchaseTaxes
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
  reason: 'WITHOUT_NCF' | 'CONSUMER' | 'OPENING_BALANCE'
}
export type Withheld606 = { concept: WithholdingConcept; rate: string; base: string; amount: string }
export type Report606 = {
  month: string
  /** De la empresa; `null` si le falta o no es válido. */
  taxId: string | null
  rows: Row606[]
  totals: { invoiced: string; itbis: string; itbisWithheld: string; isrWithheld: string; taxes: PurchaseTaxes }
  excluded: Excluded606[]
  drafts: number
  withheld: Withheld606[]
}

export const PROBLEM_LABELS: Readonly<Record<Problem606, string>> = {
  TAX_ID: t('problem606_TAX_ID'), NCF: t('problem606_NCF'),
  AMOUNT: t('problem606_AMOUNT'), DUPLICATED: t('problem606_DUPLICATED'),
}
export const REASON_LABELS: Readonly<Record<Excluded606['reason'], string>> = {
  WITHOUT_NCF: t('reason606_WITHOUT_NCF'), CONSUMER: t('reason606_CONSUMER'),
  OPENING_BALANCE: t('reason606_OPENING_BALANCE'),
}
const PAYMENT_FORMS: Readonly<Record<string, string>> = {
  '01': t('form606_CASH'), '02': t('form606_TRANSFER'), '03': t('form606_CARD'), '04': t('form606_CREDIT'), '05': t('form606_BARTER'),
  '06': t('form606_CREDIT_NOTE'), '07': t('form606_MIXED'),
}
/** `COST_TYPE_LABELS` ya empieza por el código. */
const COST_TYPES = new Map(Object.values(COST_TYPE_LABELS).map((label) => [label.slice(0, 2), label]))

export const paymentFormLabel = (code: string) => PAYMENT_FORMS[code] ?? code
export const costTypeLabel = (code: string) => COST_TYPES.get(code) ?? code
