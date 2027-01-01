import type { Schemas } from './api'
import { translator } from '@/shared/i18n'

const t = translator('sequences')

/** Contract: the backend's docs/electronic-invoicing.md. */
export type FiscalSeries = FiscalSequence['series']

export type FiscalSequence = Schemas['FiscalSequencesBody.Sequence']

export type SimulatedResult = NonNullable<FiscalSequences['simulatedResult']>

export type FiscalSequences = Schemas['FiscalSequencesBody']

/** Numbers the company declared it will not use. It cannot be undone. */
export type VoidedRange = Schemas['FiscalSequencesBody.Voided']

/** The DGII's void types that work for an unused number. */
export type VoidType = NonNullable<VoidedRange['dgiiType']>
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
export const canVoid = (fiscalSequence: FiscalSequence): fiscalSequence is FiscalSequence & { rangeEnd: number } => fiscalSequence.rangeEnd !== null && fiscalSequence.next <= fiscalSequence.rangeEnd
