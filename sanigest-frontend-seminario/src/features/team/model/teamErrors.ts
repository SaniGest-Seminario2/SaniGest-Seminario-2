import { getErrorMessage, isApiError, isUncertainWrite } from '@/shared/api'
import { translator } from '@/shared/i18n'

const t = translator('team')

/** `refresh`: the list became outdated (or we do not know whether the change was applied) and it has to be requested again. */
export type ActionError = { message: string; refresh: boolean }

/** Errors of changing role, suspending, reactivating and removing. They are never retried automatically. */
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
 * Errors of transferring the ownership. After a 504 it is not retried: if it was committed, repeating it would give
 * 403 (the actor is no longer OWNER).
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
