import { describe, expect, it } from 'vitest'
import { breadcrumbsOf } from './breadcrumbs'

describe('breadcrumbsOf', () => {
  it.each([
    ['/customers', '/customers', []],
    ['/customers/new', '/customers', [{ label: 'Nuevo cliente' }]],
    ['/customers/7', '/customers', [{ label: 'Detalle' }]],
    ['/customers/7/edit', '/customers', [{ label: 'Detalle', to: '/customers/7' }, { label: 'Editar' }]],
    ['/inventory/transfers/7/edit', '/inventory', [{ label: 'Transferencias', to: '/inventory/transfers' }, { label: 'Detalle', to: '/inventory/transfers/7' }, { label: 'Editar' }]],
    ['/inventory/lots', '/inventory', [{ label: 'Lotes' }]],
    ['/inventory/warehouses', '/inventory', [{ label: 'Almacenes' }]],
    ['/invoices/quotes/3', '/invoices', [{ label: 'Cotizaciones', to: '/invoices/quotes' }, { label: 'Detalle' }]],
    ['/movements/reconciliation/import', '/movements', [{ label: 'Conciliación bancaria', to: '/movements/reconciliation' }, { label: 'Importar' }]],
  ])('%s', (pathname, module, expected) => {
    expect(breadcrumbsOf(pathname, module)).toEqual(expected)
  })

  it('a credit note hangs from its invoice', () => {
    expect(breadcrumbsOf('/invoices/9/credit-notes/2', '/invoices')).toEqual([{ label: 'Detalle', to: '/invoices/9' }, { label: 'Nota de crédito' }])
  })

  it('modules with tabs in view do not repeat them', () => {
    expect(breadcrumbsOf('/team/members', '/team')).toEqual([])
    expect(breadcrumbsOf('/reports/606', '/reports')).toEqual([])
  })
})
