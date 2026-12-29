import { createInstance } from 'i18next'
import enAssistant from './en/assistant'
import enCash from './en/cash'
import enClients from './en/clients'
import enCommon from './en/common'
import enCompany from './en/company'
import enCustomers from './en/customers'
import enDashboard from './en/dashboard'
import enDocuments from './en/documents'
import enImports from './en/imports'
import enInvoices from './en/invoices'
import enLayout from './en/layout'
import enLedger from './en/ledger'
import enMovements from './en/movements'
import enOnboarding from './en/onboarding'
import enPayables from './en/payables'
import enPickers from './en/pickers'
import enPlatform from './en/platform'
import enPos from './en/pos'
import enProducts from './en/products'
import enProfile from './en/profile'
import enPurchases from './en/purchases'
import enQuotes from './en/quotes'
import enReceivables from './en/receivables'
import enReconciliation from './en/reconciliation'
import enRecurring from './en/recurring'
import enReports from './en/reports'
import enSales from './en/sales'
import enSequences from './en/sequences'
import enServer from './en/server'
import enSubscription from './en/subscription'
import enSuppliers from './en/suppliers'
import enTeam from './en/team'
import esAssistant from './es/assistant'
import esCash from './es/cash'
import esClients from './es/clients'
import esCommon from './es/common'
import esCompany from './es/company'
import esCustomers from './es/customers'
import esDashboard from './es/dashboard'
import esDocuments from './es/documents'
import esImports from './es/imports'
import esInvoices from './es/invoices'
import esLayout from './es/layout'
import esLedger from './es/ledger'
import esMovements from './es/movements'
import esOnboarding from './es/onboarding'
import esPayables from './es/payables'
import esPickers from './es/pickers'
import esPlatform from './es/platform'
import esPos from './es/pos'
import esProducts from './es/products'
import esProfile from './es/profile'
import esPurchases from './es/purchases'
import esQuotes from './es/quotes'
import esReceivables from './es/receivables'
import esReconciliation from './es/reconciliation'
import esRecurring from './es/recurring'
import esReports from './es/reports'
import esSales from './es/sales'
import esSequences from './es/sequences'
import esServer from './es/server'
import esSubscription from './es/subscription'
import esSuppliers from './es/suppliers'
import esTeam from './es/team'
import { language } from './language'

/** El español es la referencia: `en/*` declara `Translation<typeof es>`, así que una clave que falte no compila. */
export const resources = {
  es: {
    common: esCommon, assistant: esAssistant, cash: esCash, clients: esClients, company: esCompany, customers: esCustomers,
    dashboard: esDashboard, documents: esDocuments, imports: esImports, invoices: esInvoices, layout: esLayout, ledger: esLedger,
    movements: esMovements, onboarding: esOnboarding, payables: esPayables, pickers: esPickers, platform: esPlatform, pos: esPos,
    products: esProducts, profile: esProfile, purchases: esPurchases, quotes: esQuotes, receivables: esReceivables, reconciliation: esReconciliation,
    recurring: esRecurring, reports: esReports, sales: esSales, sequences: esSequences, server: esServer, subscription: esSubscription, suppliers: esSuppliers,
    team: esTeam,
  },
  en: {
    common: enCommon, assistant: enAssistant, cash: enCash, clients: enClients, company: enCompany, customers: enCustomers,
    dashboard: enDashboard, documents: enDocuments, imports: enImports, invoices: enInvoices, layout: enLayout, ledger: enLedger,
    movements: enMovements, onboarding: enOnboarding, payables: enPayables, pickers: enPickers, platform: enPlatform, pos: enPos,
    products: enProducts, profile: enProfile, purchases: enPurchases, quotes: enQuotes, receivables: enReceivables, reconciliation: enReconciliation,
    recurring: enRecurring, reports: enReports, sales: enSales, sequences: enSequences, server: enServer, subscription: enSubscription, suppliers: enSuppliers,
    team: enTeam,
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
/** `t` de un módulo como parámetro: el de la pantalla o el del papel. */
export type Translator<N extends Namespace> = ReturnType<typeof translator<N>>
export type DocumentTranslator = Translator<'documents'>

export { language, languageOf, locale, LOCALES, switchLanguage, type Language } from './language'
