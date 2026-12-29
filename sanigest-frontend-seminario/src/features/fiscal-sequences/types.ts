import type { ElectronicStatus } from '@/features/invoices/model/types'
import { translator } from '@/shared/i18n'

const t = translator('sequences')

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
  '01': t('voidType_01'), '02': t('voidType_02'), '03': t('voidType_03'), '08': t('voidType_08'), '09': t('voidType_09'), '10': t('voidType_10'),
}

/** `dgiiType`, solo y siempre en una serie tradicional; vacío lo rechaza el servidor. */
export type VoidRequest = { from: number; to: number; reason: string; dgiiType?: VoidType | '' }
export type SequenceRange = { from: number; to: number; expiresOn?: string }

export const SERIES_LABELS: Readonly<Record<FiscalSeries, string>> = {
  B01: t('series_B01'), B02: t('series_B02'), B04: t('series_B04'), B14: t('series_B14'), B15: t('series_B15'),
  E31: t('series_E31'), E32: t('series_E32'), E34: t('series_E34'), E44: t('series_E44'), E45: t('series_E45'),
}
export const isElectronic = (series: FiscalSeries) => series.startsWith('E')

export const SIMULATED_RESULT_LABELS: Readonly<Record<SimulatedResult, string>> = {
  ACCEPTED: t('result_ACCEPTED'), ACCEPTED_CONDITIONAL: t('result_ACCEPTED_CONDITIONAL'), REJECTED: t('result_REJECTED'),
  IN_PROCESS: t('result_IN_PROCESS'), UNAVAILABLE: t('result_UNAVAILABLE'),
}

/** Le quedan números sin usar en el rango cargado. */
export const canVoid = (s: FiscalSequence): s is FiscalSequence & { rangeEnd: number } => s.rangeEnd !== null && s.next <= s.rangeEnd
