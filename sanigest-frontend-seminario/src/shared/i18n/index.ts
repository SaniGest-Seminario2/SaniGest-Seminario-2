import { createInstance } from 'i18next'
import enCash from './en/cash'
import enCommon from './en/common'
import enLayout from './en/layout'
import enProfile from './en/profile'
import esCash from './es/cash'
import esCommon from './es/common'
import esLayout from './es/layout'
import esProfile from './es/profile'
import { language } from './language'

/** El español es la referencia: `en/*` declara `Translation<typeof es>`, así que una clave que falte no compila. */
export const resources = {
  es: { common: esCommon, cash: esCash, layout: esLayout, profile: esProfile },
  en: { common: enCommon, cash: enCash, layout: enLayout, profile: enProfile },
}

const i18n = createInstance()
void i18n.init({
  lng: language,
  fallbackLng: 'es',
  resources,
  ns: Object.keys(resources.es),
  defaultNS: 'common',
  // Síncrono: los textos se usan al cargar los módulos.
  initAsync: false,
  // React ya escapa lo que pinta.
  interpolation: { escapeValue: false },
})

/** `t` de un módulo: `const t = translator('cash')`. Se puede llamar al cargar el archivo, sin hooks. */
export const translator = <N extends keyof typeof resources.es>(namespace: N) => i18n.getFixedT(null, namespace)

export { language, languageOf, locale, LOCALES, switchLanguage, type Language } from './language'
