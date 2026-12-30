import { translator } from '@/shared/i18n'

const t = translator('company')

/** Texts of the settings tab (the tests reuse them). */
export const MESSAGES = {
  notAvailable: t('unavailable'),
  saved: t('saved'),
  conflict: t('conflict'),
  forbidden: t('forbidden'),
  uncertain: t('uncertain'),
} as const
