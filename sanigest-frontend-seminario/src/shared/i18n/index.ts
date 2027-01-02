import { createInstance } from 'i18next'
import enAssistant from './en/assistant'
import enAudit from './en/audit'
import enCash from './en/cash'
import enClients from './en/clients'
import enCommon from './en/common'
import enCompany from './en/company'
import enCustomers from './en/customers'
import enDashboard from './en/dashboard'
import enDocuments from './en/documents'
import enImports from './en/imports'
import enInventory from './en/inventory'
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
import enTransfers from './en/transfers'
import esAssistant from './es/assistant'
import esAudit from './es/audit'
import esCash from './es/cash'
import esClients from './es/clients'
import esCommon from './es/common'
import esCompany from './es/company'
import esCustomers from './es/customers'
import esDashboard from './es/dashboard'
import esDocuments from './es/documents'
import esImports from './es/imports'
import esInventory from './es/inventory'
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
import esTransfers from './es/transfers'
import { language, type Language } from './language'

/** Spanish is the reference: `en/*` declares `Translation<typeof es>`, so a missing key does not compile. */
export const resources = {
  es: {
    common: esCommon, assistant: esAssistant, audit: esAudit, cash: esCash, clients: esClients, company: esCompany, customers: esCustomers,
    dashboard: esDashboard, documents: esDocuments, imports: esImports, inventory: esInventory, invoices: esInvoices, layout: esLayout, ledger: esLedger,
    movements: esMovements, onboarding: esOnboarding, payables: esPayables, pickers: esPickers, platform: esPlatform, pos: esPos,
    products: esProducts, profile: esProfile, purchases: esPurchases, quotes: esQuotes, receivables: esReceivables, reconciliation: esReconciliation,
    recurring: esRecurring, reports: esReports, sales: esSales, sequences: esSequences, server: esServer, subscription: esSubscription, suppliers: esSuppliers,
    team: esTeam, transfers: esTransfers,
  },
  en: {
    common: enCommon, assistant: enAssistant, audit: enAudit, cash: enCash, clients: enClients, company: enCompany, customers: enCustomers,
    dashboard: enDashboard, documents: enDocuments, imports: enImports, inventory: enInventory, invoices: enInvoices, layout: enLayout, ledger: enLedger,
    movements: enMovements, onboarding: enOnboarding, payables: enPayables, pickers: enPickers, platform: enPlatform, pos: enPos,
    products: enProducts, profile: enProfile, purchases: enPurchases, quotes: enQuotes, receivables: enReceivables, reconciliation: enReconciliation,
    recurring: enRecurring, reports: enReports, sales: enSales, sequences: enSequences, server: enServer, subscription: enSubscription, suppliers: enSuppliers,
    team: enTeam, transfers: enTransfers,
  },
}

const i18n = createInstance()
void i18n.init({
  lng: language,
  fallbackLng: 'es',
  resources,
  ns: Object.keys(resources.es),
  defaultNS: 'common',
  // Synchronous: the texts are used while the modules load.
  initAsync: false,
  // React already escapes what it paints.
  interpolation: { escapeValue: false },
})

export type Namespace = keyof typeof resources.es

/** `t` of a module: `const t = translator('cash')`. It can be called while the file loads, without hooks. */
export const translator = <N extends Namespace>(namespace: N) => i18n.getFixedT(null, namespace)
/** Language of the documents with an NCF: that of the tax authority, whatever the company's is. */
export const TAX_LANGUAGE: Language = 'es'
/** `t` in a given language: what is printed (see `usePrintTranslator`). */
export const translatorIn = <N extends Namespace>(printed: Language, namespace: N) => i18n.getFixedT(printed, namespace)
/** `t` of a module as a parameter: the screen's or the paper's. */
export type Translator<N extends Namespace> = ReturnType<typeof translator<N>>
export type DocumentTranslator = Translator<'documents'>

export { language, languageOf, locale, LOCALES, paperLanguage, setPaperLanguage, switchLanguage, type Language } from './language'
