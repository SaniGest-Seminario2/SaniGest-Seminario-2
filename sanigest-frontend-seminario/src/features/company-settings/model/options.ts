import type { SelectOption } from '@/shared/ui'
import { trimPercent } from '@/shared/lib/businessDate'
import { ITBIS_RATES, type DATE_FORMATS, type FISCAL_YEAR_START_MONTHS, type INVOICING_MODES, type ReceiptType, type VALUATION_METHODS } from './types'

/** Textos de las opciones: los de la maqueta (pages/empresas.html, data-panel="configuracion"). */

export const LANGUAGE_OPTIONS: SelectOption[] = [{ value: 'es-DO', label: 'Español' }]

const MONTH_LABELS: Record<(typeof FISCAL_YEAR_START_MONTHS)[number], string> = { 1: 'Enero', 4: 'Abril', 7: 'Julio', 10: 'Octubre' }
export const FISCAL_YEAR_OPTIONS: SelectOption[] = Object.entries(MONTH_LABELS).map(([value, label]) => ({ value, label }))

const DATE_FORMAT_LABELS: Record<(typeof DATE_FORMATS)[number], string> = { 'DD/MM/YYYY': 'DD/MM/AAAA', 'YYYY-MM-DD': 'AAAA-MM-DD' }
export const DATE_FORMAT_OPTIONS: SelectOption[] = Object.entries(DATE_FORMAT_LABELS).map(([value, label]) => ({ value, label }))

export const ITBIS_OPTIONS: SelectOption[] = ITBIS_RATES.map((value) => ({ value, label: `${trimPercent(value)}%` }))

const INVOICING_LABELS: Record<(typeof INVOICING_MODES)[number], string> = {
  UNSET: 'Por configurar', ELECTRONIC: 'Electrónica', TRADITIONAL: 'Tradicional',
}
export const INVOICING_OPTIONS: SelectOption[] = Object.entries(INVOICING_LABELS).map(([value, label]) => ({ value, label }))

export const RECEIPT_TYPE_LABELS: Record<ReceiptType, string> = {
  B01: 'Crédito fiscal', B02: 'Consumo', B04: 'Nota de crédito', B14: 'Regímenes especiales', B15: 'Gubernamental',
}

const VALUATION_LABELS: Record<(typeof VALUATION_METHODS)[number], string> = {
  UNSET: 'Por configurar', WEIGHTED_AVERAGE: 'Promedio ponderado', FIFO: 'PEPS',
}
export const VALUATION_OPTIONS: SelectOption[] = Object.entries(VALUATION_LABELS).map(([value, label]) => ({ value, label }))

/** Decimales de las cantidades: los que admite el contrato (0–4). */
export const QUANTITY_DECIMALS_OPTIONS: SelectOption[] = [0, 1, 2, 3, 4].map((n) => ({
  value: String(n), label: n === 0 ? 'Sin decimales' : `${n} ${n === 1 ? 'decimal' : 'decimales'}`,
}))

/** Plazos de crédito habituales, los mismos de los proveedores. */
export const CREDIT_TERM_PRESETS = [15, 30, 45, 60, 90] as const

/** Plazos habituales y, si la empresa guardó otro (el contrato admite 1–365), también ese, para no perderlo. */
export function creditTermOptions(current: number | null | undefined): SelectOption[] {
  const days: number[] = [...CREDIT_TERM_PRESETS]
  if (typeof current === 'number' && Number.isInteger(current) && !days.includes(current)) days.push(current)
  return days.sort((a, b) => a - b).map((d) => ({ value: String(d), label: `${d} días` }))
}
