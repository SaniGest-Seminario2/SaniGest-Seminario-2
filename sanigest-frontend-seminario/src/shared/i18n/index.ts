import { createInstance } from 'i18next'
import enCash from './en/cash'
import enCommon from './en/common'
import enDocuments from './en/documents'
import enInvoices from './en/invoices'
import enLayout from './en/layout'
import enPickers from './en/pickers'
import enPos from './en/pos'
import enProfile from './en/profile'
import enQuotes from './en/quotes'
import enRecurring from './en/recurring'
import enSales from './en/sales'
import esCash from './es/cash'
import esCommon from './es/common'
import esDocuments from './es/documents'
import esInvoices from './es/invoices'
import esLayout from './es/layout'
import esPickers from './es/pickers'
import esPos from './es/pos'
import esProfile from './es/profile'
import esQuotes from './es/quotes'
import esRecurring from './es/recurring'
import esSales from './es/sales'
import { language } from './language'

/** El español es la referencia: `en/*` declara `Translation<typeof es>`, así que una clave que falte no compila. */
export const resources = {
  es: {
    common: esCommon, cash: esCash, documents: esDocuments, invoices: esInvoices, layout: esLayout,
    pickers: esPickers, pos: esPos, profile: esProfile, quotes: esQuotes, recurring: esRecurring, sales: esSales,
  },
  en: {
    common: enCommon, cash: enCash, documents: enDocuments, invoices: enInvoices, layout: enLayout,
    pickers: enPickers, pos: enPos, profile: enProfile, quotes: enQuotes, recurring: enRecurring, sales: enSales,
  },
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

export type Namespace = keyof typeof resources.es

/** `t` de un módulo: `const t = translator('cash')`. Se puede llamar al cargar el archivo, sin hooks. */
export const translator = <N extends Namespace>(namespace: N) => i18n.getFixedT(null, namespace)
/** Siempre en español: lo que se imprime para un cliente (ver `usePrintTranslator`). */
export const spanishTranslator = <N extends Namespace>(namespace: N) => i18n.getFixedT('es', namespace)
/** `t` de los documentos: el de la pantalla o el del papel. */
export type DocumentTranslator = ReturnType<typeof translator<'documents'>>

export { language, languageOf, locale, LOCALES, switchLanguage, type Language } from './language'
