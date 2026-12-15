import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'

/** `refresh`: la lista quedó desactualizada (o no sabemos si el cambio se aplicó) y hay que volver a pedirla. */
export type ActionError = { message: string; refresh: boolean }

/** Errores de cambiar rol, suspender, reactivar y dar de baja. Nunca se reintenta automáticamente. */
export function memberActionError(error: unknown): ActionError {
  if (isUncertainWrite(error)) {
    return { message: 'No pudimos confirmar el cambio. Actualizamos la lista para que verifiques.', refresh: true }
  }
  if (isApiError(error)) {
    switch (error.status) {
      case 400: return { message: error.detail ?? error.message, refresh: false }
      case 403: return { message: 'No tienes permiso para administrar a este miembro.', refresh: false }
      case 404: return { message: 'Este miembro ya no pertenece a la empresa.', refresh: true }
      case 409: return {
        message: 'Otro usuario modificó este miembro al mismo tiempo. Actualizamos la lista; inténtalo de nuevo.',
        refresh: true,
      }
    }
  }
  return { message: getErrorMessage(error), refresh: false }
}

/**
 * Errores de transferir la propiedad. Tras un 504 no se reintenta: si se confirmó, repetirla daría 403 (el actor ya
 * no es OWNER).
 */
export function transferError(error: unknown): ActionError {
  if (isUncertainWrite(error)) {
    return { message: 'No pudimos confirmar la transferencia. Actualizamos los datos para que verifiques.', refresh: true }
  }
  if (isApiError(error)) {
    switch (error.status) {
      case 400: return { message: error.detail ?? error.message, refresh: false }
      case 403: return { message: 'Solo el propietario puede transferir la empresa.', refresh: true }
      case 404: return { message: 'Ese usuario ya no es miembro.', refresh: true }
    }
  }
  return { message: getErrorMessage(error), refresh: false }
}
