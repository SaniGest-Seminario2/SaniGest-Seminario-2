/** Contrato: docs/electronic-invoicing.md del backend. */
export type FiscalSeries = 'B01' | 'B02' | 'B04' | 'E31' | 'E32' | 'E34'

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
}

export type SequenceRange = { from: number; to: number; expiresOn?: string }

export const SERIES_LABELS: Readonly<Record<FiscalSeries, string>> = {
  B01: 'Crédito fiscal', B02: 'Consumidor final', B04: 'Nota de crédito', E31: 'Crédito fiscal electrónico', E32: 'Consumo electrónico',
  E34: 'Nota de crédito electrónica',
}
export const isElectronic = (series: FiscalSeries) => series.startsWith('E')

export const SIMULATED_RESULT_LABELS: Readonly<Record<SimulatedResult, string>> = {
  ACCEPTED: 'Acepta', ACCEPTED_CONDITIONAL: 'Acepta con observaciones', REJECTED: 'Rechaza', IN_PROCESS: 'Queda en proceso',
  UNAVAILABLE: 'No responde (se reintenta)',
}
