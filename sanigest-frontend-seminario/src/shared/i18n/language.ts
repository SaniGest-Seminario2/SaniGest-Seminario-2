import { featureFlags } from '@/shared/config/env'

/** Idiomas de la interfaz y la etiqueta con la que los guarda user-service (`UserPolicy.LOCALES`). */
export const LOCALES = { es: 'es-DO', en: 'en-US' } as const
export type Language = keyof typeof LOCALES

const KEY = 'sanigest.language'

/** `"en-US"` → `"en"`; `null` si no es un idioma de la interfaz (o el usuario aún no eligió). */
export function languageOf(locale: string | null | undefined): Language | null {
  return (Object.keys(LOCALES) as Language[]).find((l) => LOCALES[l] === locale) ?? null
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
 * Idioma de esta carga de la página. No cambia mientras está abierta: muchos textos y formatos son constantes de módulo,
 * así que cambiar de idioma recarga ({@link switchLanguage}).
 */
export const language: Language = readLanguage()

/** Para `Intl`. Las fechas siguen siendo `DD/MM/AAAA` en los dos idiomas (ver shared/lib/formatDate.ts). */
export const locale: string = LOCALES[language]

/**
 * Pasa la interfaz al idioma del usuario y recarga la página. Devuelve `false` si no hay nada que cambiar o el navegador
 * no deja guardarlo: sin esa comprobación, recargaría sin fin.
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
