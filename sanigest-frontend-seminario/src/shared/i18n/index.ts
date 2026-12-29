import { createInstance } from 'i18next'
import enCash from './en/cash'
import enCommon from './en/common'
import enCustomers from './en/customers'
import enDocuments from './en/documents'
import enImports from './en/imports'
import enInvoices from './en/invoices'
import enLayout from './en/layout'
import enPickers from './en/pickers'
import enPos from './en/pos'
import enProducts from './en/products'
import enProfile from './en/profile'
import enQuotes from './en/quotes'
import enRecurring from './en/recurring'
import enSales from './en/sales'
import enSuppliers from './en/suppliers'
import esCash from './es/cash'
import esCommon from './es/common'
import esCustomers from './es/customers'
import esDocuments from './es/documents'
import esImports from './es/imports'
import esInvoices from './es/invoices'
import esLayout from './es/layout'
import esPickers from './es/pickers'
import esPos from './es/pos'
import esProducts from './es/products'
import esProfile from './es/profile'
import esQuotes from './es/quotes'
import esRecurring from './es/recurring'
import esSales from './es/sales'
import esSuppliers from './es/suppliers'
import { language } from './language'

/** El español es la referencia: `en/*` declara `Translation<typeof es>`, así que una clave que falte no compila. */
export const resources = {
  es: {
    common: esCommon, cash: esCash, customers: esCustomers, documents: esDocuments, imports: esImports, invoices: esInvoices,
    layout: esLayout, pickers: esPickers, pos: esPos, products: esProducts, profile: esProfile, quotes: esQuotes,
    recurring: esRecurring, sales: esSales, suppliers: esSuppliers,
  },
  en: {
    common: enCommon, cash: enCash, customers: enCustomers, documents: enDocuments, imports: enImports, invoices: enInvoices,
    layout: enLayout, pickers: enPickers, pos: enPos, products: enProducts, profile: enProfile, quotes: enQuotes,
    recurring: enRecurring, sales: enSales, suppliers: enSuppliers,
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
