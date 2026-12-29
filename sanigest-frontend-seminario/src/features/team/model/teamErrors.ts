import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('team')

/** `refresh`: la lista quedó desactualizada (o no sabemos si el cambio se aplicó) y hay que volver a pedirla. */
export type ActionError = { message: string; refresh: boolean }

/** Errores de cambiar rol, suspender, reactivar y dar de baja. Nunca se reintenta automáticamente. */
export function memberActionError(error: unknown): ActionError {
  if (isUncertainWrite(error)) {
    return { message: t('changeUncertain'), refresh: true }
  }
  if (isApiError(error)) {
    switch (error.status) {
      case 400: return { message: getErrorMessage(error), refresh: false }
      case 403: return { message: t('manageForbidden'), refresh: false }
      case 404: return { message: t('notMember'), refresh: true }
      case 409: return {
        message: t('memberConflict'),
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
    return { message: t('transferUncertain'), refresh: true }
  }
  if (isApiError(error)) {
    switch (error.status) {
      case 400: return { message: getErrorMessage(error), refresh: false }
      case 403: return { message: t('onlyOwner'), refresh: true }
      case 404: return { message: t('userNotMember'), refresh: true }
    }
  }
  return { message: getErrorMessage(error), refresh: false }
}
