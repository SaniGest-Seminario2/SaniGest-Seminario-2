import type { SelectOption } from '@/shared/ui'
import type { DATE_FORMATS, FISCAL_YEAR_START_MONTHS, INVOICING_MODES, VALUATION_METHODS } from './types'

/** Textos de las opciones: los de la maqueta (pages/empresas.html, data-panel="configuracion"). */

export const LANGUAGE_OPTIONS: SelectOption[] = [{ value: 'es-DO', label: 'Español' }]

const MONTH_LABELS: Record<(typeof FISCAL_YEAR_START_MONTHS)[number], string> = { 1: 'Enero', 4: 'Abril', 7: 'Julio', 10: 'Octubre' }
export const FISCAL_YEAR_OPTIONS: SelectOption[] = Object.entries(MONTH_LABELS).map(([value, label]) => ({ value, label }))

const DATE_FORMAT_LABELS: Record<(typeof DATE_FORMATS)[number], string> = { 'DD/MM/YYYY': 'DD/MM/AAAA', 'YYYY-MM-DD': 'AAAA-MM-DD' }
export const DATE_FORMAT_OPTIONS: SelectOption[] = Object.entries(DATE_FORMAT_LABELS).map(([value, label]) => ({ value, label }))

const INVOICING_LABELS: Record<(typeof INVOICING_MODES)[number], string> = {
  UNSET: 'Por configurar', ELECTRONIC: 'Electrónica', TRADITIONAL: 'Tradicional',
}
export const INVOICING_OPTIONS: SelectOption[] = Object.entries(INVOICING_LABELS).map(([value, label]) => ({ value, label }))

const VALUATION_LABELS: Record<(typeof VALUATION_METHODS)[number], string> = {
  UNSET: 'Por configurar', WEIGHTED_AVERAGE: 'Promedio ponderado', FIFO: 'PEPS',
}
export const VALUATION_OPTIONS: SelectOption[] = Object.entries(VALUATION_LABELS).map(([value, label]) => ({ value, label }))
