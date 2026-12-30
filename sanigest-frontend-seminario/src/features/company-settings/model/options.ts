import { featureFlags } from '@/shared/config/env'
import { translator } from '@/shared/i18n'
import type { SelectOption } from '@/shared/ui'
import { trimPercent } from '@/shared/lib/businessDate'
import { monthName } from '@/shared/lib/monthName'
import { FISCAL_YEAR_START_MONTHS, ITBIS_RATES, type INVOICING_MODES, type ReceiptType } from './types'

const t = translator('company')
const doc = translator('documents')

const common = translator('common')

/** Textos de las opciones: los de la maqueta (pages/empresas.html, data-panel="configuracion"). */

/** El de los correos de invitación y de la suscripción; el de la interfaz lo elige cada usuario en Mi perfil. */
export const LANGUAGE_OPTIONS: SelectOption[] = [
  { value: 'es-DO', label: t('spanish') },
  ...(featureFlags.english ? [{ value: 'en-US', label: t('english') }] : []),
]
export const LANGUAGE_HINT = featureFlags.english ? t('languageHint') : undefined

export const FISCAL_YEAR_OPTIONS: SelectOption[] = FISCAL_YEAR_START_MONTHS.map((month) => ({ value: String(month), label: monthName(month) }))

export const ITBIS_OPTIONS: SelectOption[] = ITBIS_RATES.map((value) => ({ value, label: `${trimPercent(value)}%` }))

const INVOICING_LABELS: Record<(typeof INVOICING_MODES)[number], string> = {
  UNSET: t('invoicing_UNSET'), ELECTRONIC: t('invoicing_ELECTRONIC'), TRADITIONAL: t('invoicing_TRADITIONAL'),
}
export const INVOICING_OPTIONS: SelectOption[] = Object.entries(INVOICING_LABELS).map(([value, label]) => ({ value, label }))

export const RECEIPT_TYPE_LABELS: Record<ReceiptType, string> = {
  B01: doc('receiptType_CREDITO_FISCAL'), B02: t('consumer'), B14: doc('receiptType_REGIMEN_ESPECIAL'), B15: doc('receiptType_GUBERNAMENTAL'),
}

/** Decimales de las cantidades: los que admite el contrato (0–4). */
export const QUANTITY_DECIMALS_OPTIONS: SelectOption[] = [0, 1, 2, 3, 4].map((n) => ({
  value: String(n), label: n === 0 ? t('noDecimals') : t('nDecimals', { count: n }),
}))

/** Plazos de crédito habituales, los mismos de los proveedores. */
export const CREDIT_TERM_PRESETS = [15, 30, 45, 60, 90] as const

/** Plazos habituales y, si la empresa guardó otro (el contrato admite 1–365), también ese, para no perderlo. */
export function creditTermOptions(current: number | null | undefined): SelectOption[] {
  const days: number[] = [...CREDIT_TERM_PRESETS]
  if (typeof current === 'number' && Number.isInteger(current) && !days.includes(current)) days.push(current)
  return days.sort((a, b) => a - b).map((d) => ({ value: String(d), label: common('days', { count: d }) }))
}
