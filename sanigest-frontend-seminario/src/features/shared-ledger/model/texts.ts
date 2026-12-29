import { translator } from '@/shared/i18n'

const common = translator('common')
const t = translator('ledger')

/** "vencida hace 3 días" (en rojo bajo el vencimiento). */
export const overdueText = (days: number) => t('overdueBy', { count: days })

export const EXPORT_LABEL = common('exportCsv')
export const EXPORT_FAILED = common('exportFailed')
export const MOCK_BADGE = common('mockBadge')
export const DELETE_OPENING = t('deleteOpening')
export const ONLY_WITHHOLDING = t('onlyWithholding')
export const CUSTOMER_WITHHELD = t('customerWithheld')
export const CUSTOMER_WITHHELD_HINT = t('customerWithheldHint')
export const ONLY_WITHHELD = t('onlyWithheld')
export const WITHHOLD_LABEL = t('withholdLabel')
export const RATES_HINT = t('ratesHint')
export const NO_SERVICES = t('noServices')
export const NO_ITBIS = t('noItbis')
export const ELECTRONIC_HINT = t('electronicHint')
export const PERSON_HINT = t('personHint')
