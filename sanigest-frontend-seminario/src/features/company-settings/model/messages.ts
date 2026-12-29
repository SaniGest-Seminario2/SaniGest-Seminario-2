import { translator } from '@/shared/i18n'

const t = translator('company')

/** Textos de la pestaña Configuración (los tests los reutilizan). */
export const MESSAGES = {
  notAvailable: t('unavailable'),
  saved: t('saved'),
  conflict: t('conflict'),
  forbidden: t('forbidden'),
  uncertain: t('uncertain'),
} as const
