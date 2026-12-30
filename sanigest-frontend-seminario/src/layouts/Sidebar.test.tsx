// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import { Provider } from 'react-redux'
import { MemoryRouter } from 'react-router'
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { permissionsHandler, server } from '@/test/server'
import { APP_MODULES, type AppModule } from './modules'
import { Sidebar } from './Sidebar'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => { server.resetHandlers(); vi.unstubAllEnvs() })
afterAll(() => server.close())

function renderSidebar(permissions: string[], path = '/', modules: readonly AppModule[] = APP_MODULES) {
  server.use(permissionsHandler({ 1: permissions }))
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[path]}><Sidebar id="menu" modules={modules} open onNavigate={() => {}} /></MemoryRouter>
    </Provider>,
  )
}

/** Route, text, icon (Font Awesome's `data-icon`) and group, in order. */
const MENU = [
  ['/dashboard', 'Dashboard', 'table-cells-large', undefined],
  ['/pos', 'Punto de venta', 'cash-register', 'Vender'],
  ['/invoices', 'Facturación', 'receipt', 'Vender'],
  ['/cash', 'Caja', 'wallet', 'Cobrar'],
  ['/receivables', 'Cuentas por cobrar', 'arrow-down', 'Cobrar'],
  ['/purchases', 'Compras y gastos', 'bag-shopping', 'Comprar y pagar'],
  ['/payables', 'Cuentas por pagar', 'arrow-up', 'Comprar y pagar'],
  ['/customers', 'Clientes', 'users', 'Catálogo'],
  ['/suppliers', 'Proveedores', 'truck', 'Catálogo'],
  ['/products', 'Productos y servicios', 'box', 'Catálogo'],
  ['/movements', 'Ingresos y egresos', 'right-left', 'Dinero'],
  ['/movements/reconciliation', 'Conciliación bancaria', 'building-columns', 'Dinero'],
  ['/sales', 'Ventas', 'cart-shopping', 'Reportes'],
  ['/reports', 'Reportes financieros', 'chart-line', 'Reportes'],
  ['/team', 'Empresa y equipo', 'building', 'Administración'],
]

const activeLinks = () => screen.getAllByRole('link').filter((a) => a.getAttribute('aria-current') === 'page')

describe('Sidebar', () => {
  it('APP_MODULES define el orden, los textos, los iconos y los grupos; los ítems especiales van tras su módulo', () => {
    const special = ['/cash/sessions', '/customers/new']
    expect(APP_MODULES.filter((m) => !special.includes(m.to)).map((m) => [m.to, m.label, m.icon?.iconName, m.group])).toEqual(MENU)
    const after = (to: string) => APP_MODULES[APP_MODULES.findIndex((m) => m.to === to) + 1]
    expect(after('/cash')).toMatchObject({ to: '/cash/sessions', label: 'Caja', icon: { iconName: 'wallet' } })
    expect(after('/customers')).toMatchObject({ to: '/customers/new', label: 'Nuevo cliente', icon: { iconName: 'user-plus' } })
  })

  it('agrupa los módulos y no muestra los grupos vacíos', async () => {
    vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
    renderSidebar(['COMPANY_READ', 'SUPPLIERS_READ'])
    const catalog = await screen.findByRole('group', { name: 'Catálogo' })
    expect(within(catalog).getAllByRole('link').map((a) => a.textContent)).toEqual(['Proveedores'])
    expect(screen.getAllByRole('group')).toHaveLength(2)
  })

  it('oculta los módulos sin permiso', async () => {
    renderSidebar(['MEMBERS_READ'])
    expect(await screen.findByRole('link', { name: 'Empresa y equipo' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Nuevo cliente' })).toBeNull()
    expect(screen.queryByRole('link', { name: 'Mis invitaciones' })).toBeNull()
  })

  it('muestra Empresa y equipo con cualquiera de sus permisos y Nuevo cliente con el suyo', async () => {
    renderSidebar(['COMPANY_READ', 'CUSTOMERS_CREATE'])
    expect(await screen.findByRole('link', { name: 'Nuevo cliente' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Empresa y equipo' })).toBeTruthy()
  })

  it('sin permisos no muestra módulos', async () => {
    renderSidebar([])
    await new Promise((resolve) => setTimeout(resolve, 50))
    await waitFor(() => expect(screen.queryByRole('link', { name: 'Empresa y equipo' })).toBeNull())
    expect(screen.queryByRole('link', { name: 'Nuevo cliente' })).toBeNull()
  })

  it('sin VITE_FEATURE_SUPPLIERS no hay Proveedores, aunque tenga el permiso', async () => {
    renderSidebar(['COMPANY_READ', 'SUPPLIERS_READ', 'SUPPLIERS_CREATE'])
    expect(await screen.findByRole('link', { name: 'Empresa y equipo' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Proveedores' })).toBeNull()
  })

  it('con el flag, sin SUPPLIERS_READ no hay Proveedores (ni con SUPPLIERS_CREATE)', async () => {
    vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
    renderSidebar(['COMPANY_READ', 'SUPPLIERS_CREATE'])
    expect(await screen.findByRole('link', { name: 'Empresa y equipo' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Proveedores' })).toBeNull()
  })

  it('con el flag y SUPPLIERS_READ (p. ej. VIEWER): Proveedores → /suppliers', async () => {
    vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
    renderSidebar(['SUPPLIERS_READ'])
    const link = await screen.findByRole('link', { name: 'Proveedores' })
    expect(link.getAttribute('href')).toBe('/suppliers')
  })

  it('con VITE_FEATURE_CUSTOMERS y CUSTOMERS_READ: Clientes reemplaza a Nuevo cliente', async () => {
    vi.stubEnv('VITE_FEATURE_CUSTOMERS', 'true')
    renderSidebar(['CUSTOMERS_READ', 'CUSTOMERS_CREATE'])
    expect((await screen.findByRole('link', { name: 'Clientes' })).getAttribute('href')).toBe('/customers')
    expect(screen.queryByRole('link', { name: 'Nuevo cliente' })).toBeNull()
  })

  it('Productos y servicios: con el flag y PRODUCTS_READ, después de Proveedores; sin el flag no aparece', async () => {
    vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
    vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true')
    renderSidebar(['SUPPLIERS_READ', 'PRODUCTS_READ'])
    await screen.findByRole('link', { name: 'Productos y servicios' })
    expect(screen.getAllByRole('link').map((a) => a.getAttribute('href')).filter((to) => to !== '/')).toEqual(['/suppliers', '/products'])
    cleanup()
    vi.stubEnv('VITE_FEATURE_PRODUCTS', 'false')
    renderSidebar(['SUPPLIERS_READ', 'PRODUCTS_READ'])
    await screen.findByRole('link', { name: 'Proveedores' })
    expect(screen.queryByRole('link', { name: 'Productos y servicios' })).toBeNull()
  })

  it('cada módulo visible muestra su icono, oculto para lectores de pantalla', async () => {
    // Without `useVisible` or permissions: all of them are seen.
    renderSidebar([], '/', APP_MODULES.map(({ to, label, icon }) => ({ to, label, icon })).filter((m) => m.to !== '/cash/sessions'))
    for (const [, name, icon] of MENU) {
      const svg = screen.getByRole('link', { name }).querySelector('svg')
      expect(svg?.getAttribute('data-icon')).toBe(icon)
      expect(svg?.getAttribute('aria-hidden')).toBe('true')
    }
  })

  it('tiene el logo (SaniGest / POR SANISA) y el pie fijo (SANISA / Administración & Consultoría)', async () => {
    renderSidebar([])
    const brand = screen.getByRole('link', { name: /SaniGest/ })
    expect(brand.textContent).toContain('POR SANISA')
    expect(screen.getByText('SANISA')).toBeTruthy()
    expect(screen.getByText('Administración & Consultoría')).toBeTruthy()
  })

  it('la marca enlaza al Dashboard; sin acceso a él, a `/`, que lleva a la primera pantalla permitida', async () => {
    vi.stubEnv('VITE_FEATURE_DASHBOARD', 'true')
    renderSidebar(['REPORTS_READ', 'COMPANY_READ'])
    await screen.findByRole('link', { name: 'Dashboard' })
    expect(screen.getByRole('link', { name: /SaniGest/ }).getAttribute('href')).toBe('/dashboard')
    cleanup()
    renderSidebar(['COMPANY_READ'])
    await screen.findByRole('link', { name: 'Empresa y equipo' })
    expect(screen.getByRole('link', { name: /SaniGest/ }).getAttribute('href')).toBe('/')
  })

  it('resalta el módulo por prefijo: /suppliers/123/edit → Proveedores', async () => {
    vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
    renderSidebar(['COMPANY_READ', 'SUPPLIERS_READ'], '/suppliers/123/edit')
    const link = await screen.findByRole('link', { name: 'Proveedores' })
    expect(link.getAttribute('aria-current')).toBe('page')
    expect(activeLinks()).toEqual([link])
  })

  it('con /customers y /customers/new visibles, solo se resalta el más específico', async () => {
    const both: AppModule[] = [{ to: '/customers', label: 'Clientes' }, { to: '/customers/new', label: 'Nuevo cliente' }]
    renderSidebar([], '/customers/new', both)
    expect(activeLinks().map((a) => a.textContent)).toEqual(['Nuevo cliente'])
    cleanup()
    renderSidebar([], '/customers/7', both)
    expect(activeLinks().map((a) => a.textContent)).toEqual(['Clientes'])
  })
  it('Compras y gastos: con VITE_FEATURE_PURCHASES y PURCHASES_READ → /purchases', async () => {
    vi.stubEnv('VITE_FEATURE_PURCHASES', 'true')
    renderSidebar(['PURCHASES_READ'])
    const link = await screen.findByRole('link', { name: 'Compras y gastos' })
    expect(link.getAttribute('href')).toBe('/purchases')
  })

  it('Compras y gastos: también con solo EXPENSES_READ (contador)', async () => {
    vi.stubEnv('VITE_FEATURE_PURCHASES', 'true')
    renderSidebar(['EXPENSES_READ'])
    expect(await screen.findByRole('link', { name: 'Compras y gastos' })).toBeTruthy()
  })

  it('Compras y gastos: sin el flag o sin PURCHASES_READ no aparece', async () => {
    renderSidebar(['COMPANY_READ', 'PURCHASES_READ'])
    expect(await screen.findByRole('link', { name: 'Empresa y equipo' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Compras y gastos' })).toBeNull()
    cleanup()
    vi.stubEnv('VITE_FEATURE_PURCHASES', 'true')
    renderSidebar(['COMPANY_READ', 'PURCHASES_CREATE'])
    expect(await screen.findByRole('link', { name: 'Empresa y equipo' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Compras y gastos' })).toBeNull()
  })
})
