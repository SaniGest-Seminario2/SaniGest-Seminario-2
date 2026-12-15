import type { Dispatch } from '@reduxjs/toolkit'
import { companySelected } from './activeCompanySlice'

/**
 * Última empresa elegida, para no preguntar en cada arranque. Es solo un id (no un secreto); aun así se valida
 * contra las membresías activas antes de usarlo, porque pudo perderse el acceso desde la última visita.
 */
const KEY = 'sanigest.lastCompanyId'

export function readLastCompanyId(): number | null {
  try {
    const raw = globalThis.localStorage?.getItem(KEY)
    if (raw === null || raw === undefined) return null
    const id = Number(raw)
    return Number.isInteger(id) && id > 0 ? id : null
  } catch {
    return null
  }
}

function rememberCompanyId(id: number): void {
  try {
    globalThis.localStorage?.setItem(KEY, String(id))
  } catch {
    // Sin storage (modo privado, cuota): solo se pierde la comodidad.
  }
}

/** Activa la empresa y la recuerda. La validación del id está en el `prepare` de `companySelected`. */
export function selectCompany(dispatch: Dispatch, id: number): void {
  dispatch(companySelected(id))
  rememberCompanyId(id)
}
