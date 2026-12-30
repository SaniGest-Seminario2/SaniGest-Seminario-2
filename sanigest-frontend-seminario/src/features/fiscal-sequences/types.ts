import type { ElectronicStatus } from '@/features/invoices/model/types'
import { translator } from '@/shared/i18n'

const t = translator('sequences')

/** Contract: the backend's docs/electronic-invoicing.md. */
export type FiscalSeries = 'B01' | 'B02' | 'B04' | 'B14' | 'B15' | 'E31' | 'E32' | 'E34' | 'E44' | 'E45'

export type FiscalSequence = {
  series: FiscalSeries
  /** Next number to be issued. */
  next: number
  /** Last authorized number; `null` without a loaded range. */
  rangeEnd: number | null
  expiresOn: string | null
}

export type SimulatedResult = 'ACCEPTED' | 'ACCEPTED_CONDITIONAL' | 'REJECTED' | 'IN_PROCESS' | 'UNAVAILABLE'

export type FiscalSequences = {
  sequences: FiscalSequence[]
  electronicAvailable: boolean
  /** What the simulated DGII answers; `null` with a real provider. */
  simulatedResult: SimulatedResult | null
  /** The most recent first. */
  voids: VoidedRange[]
}

/** Numbers the company declared it will not use. It cannot be undone. */
export type VoidedRange = {
  id: string
  series: FiscalSeries
  from: number
  to: number
  reason: string
  createdBy: string
  createdAt: string
  /** The DGII's response; `null` in the traditional series, which are reported in form 608. */
  status: ElectronicStatus | null
  message: string | null
  /** For the 608; `null` in the electronic series and in the voids from before it was requested. */
  dgiiType: VoidType | null
}

/** The DGII's void types that work for an unused number. */
export type VoidType = '01' | '02' | '03' | '08' | '09' | '10'
export const VOID_TYPE_LABELS: Readonly<Record<VoidType, string>> = {
  '01': t('voidType_01'), '02': t('voidType_02'), '03': t('voidType_03'), '08': t('voidType_08'), '09': t('voidType_09'), '10': t('voidType_10'),
}

/** `dgiiType`, only and always in a traditional series; the server rejects an empty one. */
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

/** It has unused numbers left in the loaded range. */
export const canVoid = (s: FiscalSequence): s is FiscalSequence & { rangeEnd: number } => s.rangeEnd !== null && s.next <= s.rangeEnd
