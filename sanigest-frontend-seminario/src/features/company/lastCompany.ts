import type { Dispatch } from '@reduxjs/toolkit'
import { companySelected } from './activeCompanySlice'

/**
 * Empresa abierta en esta pestaña, para que recargar no saque de ella (Keycloak siempre vuelve a `/`). Vive en
 * sessionStorage y se olvida al cerrar sesión: cada inicio de sesión empieza en la bienvenida. Es solo un id (no un secreto); aun así se valida
 * contra las membresías activas antes de usarlo, porque pudo perderse el acceso desde la última visita.
 */
const KEY = 'sanigest.lastCompanyId'

export function readLastCompanyId(): number | null {
  try {
    const raw = globalThis.sessionStorage?.getItem(KEY)
    if (raw === null || raw === undefined) return null
    const id = Number(raw)
    return Number.isInteger(id) && id > 0 ? id : null
  } catch {
    return null
  }
}

function rememberCompanyId(id: number): void {
  try {
    globalThis.sessionStorage?.setItem(KEY, String(id))
  } catch {
    // Sin storage (modo privado, cuota): solo se pierde la comodidad.
  }
}

/** Al cerrar sesión o volver a iniciarla: el siguiente arranque muestra la bienvenida. */
export function forgetLastCompany(): void {
  try {
    globalThis.sessionStorage?.removeItem(KEY)
  } catch {
    // Sin storage no había nada recordado.
  }
}

/** Activa la empresa y la recuerda. La validación del id está en el `prepare` de `companySelected`. */
export function selectCompany(dispatch: Dispatch, id: number): void {
  dispatch(companySelected(id))
  rememberCompanyId(id)
}
