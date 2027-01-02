import { translator } from '@/shared/i18n'

const t = translator('layout')

/** A step of the path after the module. Without `to` it is the current screen. */
export type Breadcrumb = { label: string; to?: string }

/** Screens with a name of their own. The others are named by their last segment. */
const SCREENS: Readonly<Record<string, string>> = {
  '/cash/sessions': t('cashSessions'),
  '/customers/new': t('newCustomer'),
  '/inventory/lots': t('lots'),
  '/inventory/serials': t('serials'),
  '/inventory/transfers': t('transfers'),
  '/inventory/transfers/new': t('newTransfer'),
  '/inventory/warehouses': t('warehouses'),
  '/invoices/new': t('newInvoice'),
  '/invoices/quotes': t('quotes'),
  '/invoices/quotes/new': t('newQuote'),
  '/invoices/recurring': t('recurring'),
  '/invoices/recurring/new': t('newRecurring'),
  '/movements/reconciliation': t('reconciliation'),
  '/payables/by-supplier': t('agingBySupplier'),
  '/products/categories': t('productCategories'),
  '/products/count': t('stockCount'),
  '/products/new': t('newProduct'),
  '/products/price-lists': t('priceLists'),
  '/products/price-lists/new': t('newPriceList'),
  '/purchases/new': t('newPurchase'),
  '/purchases/received': t('receivedInvoices'),
  '/receivables/by-customer': t('agingByCustomer'),
  '/suppliers/new': t('newSupplier'),
}
const SEGMENTS: Readonly<Record<string, string>> = { edit: t('edit'), import: t('import') }
/** Their screens are tabs in view: repeating them in the path adds nothing. */
const WITH_TABS: ReadonlySet<string> = new Set(['/team', '/reports'])
/** Segments without a screen of their own, with the name of the one below them. */
const SCREENS_BELOW: Readonly<Record<string, string>> = { 'credit-notes': t('creditNote'), variants: t('newVariants') }

/** Path from the module to the current screen: `/customers/7/edit` → Detalle › Editar. */
export function breadcrumbsOf(pathname: string, modulePath: string): Breadcrumb[] {
  if (WITH_TABS.has(modulePath)) return []
  const segments = pathname.slice(modulePath.length).split('/').filter(Boolean)
  const crumbs: Breadcrumb[] = []
  let to = modulePath
  segments.forEach((segment, index) => {
    to += `/${segment}`
    if (Object.hasOwn(SCREENS_BELOW, segment)) return
    const label = SCREENS[to] ?? SEGMENTS[segment] ?? SCREENS_BELOW[segments[index - 1]] ?? t('detail')
    crumbs.push(index === segments.length - 1 ? { label } : { label, to })
  })
  return crumbs
}
