import { featureFlags } from '@/shared/config/env'

/** Languages of the interface and the tag user-service stores them with (`UserPolicy.LOCALES`). */
export const LOCALES = { es: 'es-DO', en: 'en-US' } as const
export type Language = keyof typeof LOCALES

const KEY = 'sanigest.language'

/** `"en-US"` → `"en"`; `null` if it is not a language of the interface (or the user has not chosen yet). */
export function languageOf(locale: string | null | undefined): Language | null {
  return (Object.keys(LOCALES) as Language[]).find((line) => LOCALES[line] === locale) ?? null
}

function readLanguage(): Language {
  if (!featureFlags.english) return 'es'
  try {
    return languageOf(globalThis.localStorage?.getItem(KEY)) ?? 'es'
  } catch {
    return 'es'
  }
}

/**
 * Language of this page load. It does not change while it is open: many texts and formats are module constants, so
 * changing the language reloads ({@link switchLanguage}).
 */
export const language: Language = readLanguage()

/** Language of the active company, for what it prints. Unlike `language`, it changes with the company and without reloading. */
let paper: Language = 'es'
export const paperLanguage = (): Language => paper
/** @param companyLocale `null` or unknown: Spanish */
export function setPaperLanguage(companyLocale: string | null | undefined): void {
  paper = languageOf(companyLocale) ?? 'es'
}

/** For `Intl`. Dates are still `DD/MM/YYYY` in both languages (see shared/lib/formatDate.ts). */
export const locale: string = LOCALES[language]

/**
 * Switches the interface to the user's language and reloads the page. It returns `false` if there is nothing to change
 * or the browser does not allow storing it: without that check, it would reload endlessly.
 */
export function switchLanguage(userLocale: string | null | undefined): boolean {
  const next = languageOf(userLocale)
  if (!featureFlags.english || next === null || next === language) return false
  try {
    localStorage.setItem(KEY, LOCALES[next])
  } catch {
    return false
  }
  if (readLanguage() !== next) return false
  window.location.reload()
  return true
}
