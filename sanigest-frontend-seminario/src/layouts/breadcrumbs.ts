/** Un paso de la ruta después del módulo. Sin `to` es la pantalla actual. */
export type Crumb = { label: string; to?: string }

/** Pantallas con nombre propio. Las demás se nombran por su último tramo. */
const SCREENS: Readonly<Record<string, string>> = {
  '/cash/sessions': 'Historial de turnos',
  '/customers/new': 'Nuevo cliente',
  '/invoices/new': 'Nueva factura',
  '/invoices/quotes': 'Cotizaciones',
  '/invoices/quotes/new': 'Nueva cotización',
  '/invoices/recurring': 'Facturas recurrentes',
  '/invoices/recurring/new': 'Nueva factura recurrente',
  '/movements/reconciliation': 'Conciliación bancaria',
  '/payables/by-supplier': 'Antigüedad por proveedor',
  '/products/count': 'Conteo físico',
  '/products/new': 'Nuevo artículo',
  '/purchases/new': 'Nueva compra o gasto',
  '/purchases/received': 'Facturas recibidas',
  '/receivables/by-customer': 'Antigüedad por cliente',
  '/suppliers/new': 'Nuevo proveedor',
}
const SEGMENTS: Readonly<Record<string, string>> = { edit: 'Editar', import: 'Importar' }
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
    const label = SCREENS[to] ?? SEGMENTS[segment] ?? (segments[index - 1] === 'credit-notes' ? 'Nota de crédito' : 'Detalle')
    crumbs.push(index === segments.length - 1 ? { label } : { label, to })
  })
  return crumbs
}
