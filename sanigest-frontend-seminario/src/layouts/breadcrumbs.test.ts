import { describe, expect, it } from 'vitest'
import { breadcrumbsOf } from './breadcrumbs'

describe('breadcrumbsOf', () => {
  it.each([
    ['/customers', '/customers', []],
    ['/customers/new', '/customers', [{ label: 'Nuevo cliente' }]],
    ['/customers/7', '/customers', [{ label: 'Detalle' }]],
    ['/customers/7/edit', '/customers', [{ label: 'Detalle', to: '/customers/7' }, { label: 'Editar' }]],
    ['/invoices/quotes/3', '/invoices', [{ label: 'Cotizaciones', to: '/invoices/quotes' }, { label: 'Detalle' }]],
    ['/movements/reconciliation/import', '/movements', [{ label: 'Conciliación bancaria', to: '/movements/reconciliation' }, { label: 'Importar' }]],
  ])('%s', (pathname, module, expected) => {
    expect(breadcrumbsOf(pathname, module)).toEqual(expected)
  })

  it('una nota de crédito cuelga de su factura', () => {
    expect(breadcrumbsOf('/invoices/9/credit-notes/2', '/invoices')).toEqual([{ label: 'Detalle', to: '/invoices/9' }, { label: 'Nota de crédito' }])
  })

  it('los módulos con pestañas a la vista no las repiten', () => {
    expect(breadcrumbsOf('/team/members', '/team')).toEqual([])
    expect(breadcrumbsOf('/reports/606', '/reports')).toEqual([])
  })
})
