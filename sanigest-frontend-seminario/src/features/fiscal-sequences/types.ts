import type { ElectronicStatus } from '@/features/invoices/model/types'

/** Contrato: docs/electronic-invoicing.md del backend. */
export type FiscalSeries = 'B01' | 'B02' | 'B04' | 'B14' | 'B15' | 'E31' | 'E32' | 'E34' | 'E44' | 'E45'

export type FiscalSequence = {
  series: FiscalSeries
  /** Próximo número que se emitirá. */
  next: number
  /** Último número autorizado; `null` sin rango cargado. */
  rangeEnd: number | null
  expiresOn: string | null
}

export type SimulatedResult = 'ACCEPTED' | 'ACCEPTED_CONDITIONAL' | 'REJECTED' | 'IN_PROCESS' | 'UNAVAILABLE'

export type FiscalSequences = {
  sequences: FiscalSequence[]
  electronicAvailable: boolean
  /** Qué responde la DGII simulada; `null` con un proveedor real. */
  simulatedResult: SimulatedResult | null
  /** Los más recientes primero. */
  voids: VoidedRange[]
}

/** Números que la empresa declaró que no usará. No se deshace. */
export type VoidedRange = {
  id: string
  series: FiscalSeries
  from: number
  to: number
  reason: string
  createdBy: string
  createdAt: string
  /** Respuesta de la DGII; `null` en las series tradicionales, que se reportan en el formato 608. */
  status: ElectronicStatus | null
  message: string | null
  /** Para el 608; `null` en las series electrónicas y en las anulaciones anteriores a pedirlo. */
  dgiiType: VoidType | null
}

/** Tipos de anulación de la DGII que sirven para un número sin usar. */
export type VoidType = '01' | '02' | '03' | '08' | '09' | '10'
export const VOID_TYPE_LABELS: Readonly<Record<VoidType, string>> = {
  '01': '01 · Deterioro de factura preimpresa', '02': '02 · Errores de impresión (factura preimpresa)', '03': '03 · Impresión defectuosa',
  '08': '08 · Errores en secuencia de NCF', '09': '09 · Por cese de operaciones', '10': '10 · Pérdida o hurto de talonarios',
}

/** `dgiiType`, solo y siempre en una serie tradicional; vacío lo rechaza el servidor. */
export type VoidRequest = { from: number; to: number; reason: string; dgiiType?: VoidType | '' }
export type SequenceRange = { from: number; to: number; expiresOn?: string }

export const SERIES_LABELS: Readonly<Record<FiscalSeries, string>> = {
  B01: 'Crédito fiscal', B02: 'Consumidor final', B04: 'Nota de crédito', B14: 'Regímenes especiales', B15: 'Gubernamental', E31: 'Crédito fiscal electrónico', E32: 'Consumo electrónico',
  E34: 'Nota de crédito electrónica', E44: 'Regímenes especiales electrónico', E45: 'Gubernamental electrónico',
}
export const isElectronic = (series: FiscalSeries) => series.startsWith('E')

export const SIMULATED_RESULT_LABELS: Readonly<Record<SimulatedResult, string>> = {
  ACCEPTED: 'Acepta', ACCEPTED_CONDITIONAL: 'Acepta con observaciones', REJECTED: 'Rechaza', IN_PROCESS: 'Queda en proceso',
  UNAVAILABLE: 'No responde (se reintenta)',
}

/** Le quedan números sin usar en el rango cargado. */
export const canVoid = (s: FiscalSequence): s is FiscalSequence & { rangeEnd: number } => s.rangeEnd !== null && s.next <= s.rangeEnd
