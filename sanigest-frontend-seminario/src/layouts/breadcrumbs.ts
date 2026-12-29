import { translator } from '@/shared/i18n'

const t = translator('layout')

/** Un paso de la ruta después del módulo. Sin `to` es la pantalla actual. */
export type Crumb = { label: string; to?: string }

/** Pantallas con nombre propio. Las demás se nombran por su último tramo. */
const SCREENS: Readonly<Record<string, string>> = {
  '/cash/sessions': t('cashSessions'),
  '/customers/new': t('newCustomer'),
  '/invoices/new': t('newInvoice'),
  '/invoices/quotes': t('quotes'),
  '/invoices/quotes/new': t('newQuote'),
  '/invoices/recurring': t('recurring'),
  '/invoices/recurring/new': t('newRecurring'),
  '/movements/reconciliation': t('reconciliation'),
  '/payables/by-supplier': t('agingBySupplier'),
  '/products/count': t('stockCount'),
  '/products/new': t('newProduct'),
  '/purchases/new': t('newPurchase'),
  '/purchases/received': t('receivedInvoices'),
  '/receivables/by-customer': t('agingByCustomer'),
  '/suppliers/new': t('newSupplier'),
}
const SEGMENTS: Readonly<Record<string, string>> = { edit: t('edit'), import: t('import') }
/** Sus pantallas son pestañas a la vista: repetirlas en la ruta no agrega nada. */
const WITH_TABS: ReadonlySet<string> = new Set(['/team', '/reports'])
/** Tramos sin pantalla propia. */
const NOT_A_SCREEN: ReadonlySet<string> = new Set(['credit-notes'])

/** Ruta desde el módulo hasta la pantalla actual: `/customers/7/edit` → Detalle › Editar. */
export function breadcrumbsOf(pathname: string, modulePath: string): Crumb[] {
  if (WITH_TABS.has(modulePath)) return []
  const segments = pathname.slice(modulePath.length).split('/').filter(Boolean)
  const crumbs: Crumb[] = []
  let to = modulePath
  segments.forEach((segment, index) => {
    to += `/${segment}`
    if (NOT_A_SCREEN.has(segment)) return
    const label = SCREENS[to] ?? SEGMENTS[segment] ?? (segments[index - 1] === 'credit-notes' ? t('creditNote') : t('detail'))
    crumbs.push(index === segments.length - 1 ? { label } : { label, to })
  })
  return crumbs
}
