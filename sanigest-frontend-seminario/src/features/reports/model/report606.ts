import { COST_TYPE_LABELS } from '@/features/purchases/model/types'
import type { Schemas } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('reports')

/** Form 606 of a month (the backend's docs/tax-report-606.md). The codes are the DGII's. */
export type Row606 = Schemas['Report606Body.Row']
export type Problem606 = Row606['problems'][number]
export type Excluded606 = Schemas['Report606Body.Excluded']
export type Withheld606 = Schemas['Report606Body.Withheld']
export type Report606 = Schemas['Report606Body']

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
/** `COST_TYPE_LABELS` already starts with the code. */
const COST_TYPES = new Map(Object.values(COST_TYPE_LABELS).map((label) => [label.slice(0, 2), label]))

export const paymentFormLabel = (code: string) => PAYMENT_FORMS[code] ?? code
export const costTypeLabel = (code: string) => COST_TYPES.get(code) ?? code
