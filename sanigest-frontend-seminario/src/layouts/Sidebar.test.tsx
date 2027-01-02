// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { Provider } from 'react-redux'
import { MemoryRouter } from 'react-router'
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { permissionsHandler, server } from '@/test/server'
import { APP_MODULES, GROUP_ICONS, type AppModule } from './modules'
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
  ['/inventory', 'Existencias', 'boxes-stacked', 'Inventario'],
  ['/inventory/transfers', 'Transferencias', 'dolly', 'Inventario'],
  ['/inventory/warehouses', 'Almacenes', 'warehouse', 'Inventario'],
  ['/movements', 'Ingresos y egresos', 'right-left', 'Dinero'],
  ['/movements/reconciliation', 'Conciliación bancaria', 'building-columns', 'Dinero'],
  ['/sales', 'Ventas', 'cart-shopping', 'Reportes'],
  ['/reports', 'Reportes financieros', 'chart-line', 'Reportes'],
  ['/team', 'Empresa y equipo', 'building', 'Administración'],
]

const activeLinks = () => screen.getAllByRole('link').filter((element) => element.getAttribute('aria-current') === 'page')

describe('Sidebar', () => {
  it('APP_MODULES defines the order, the texts, the icons and the groups; special items go after their module', () => {
    const special = ['/cash/sessions', '/customers/new']
    expect(APP_MODULES.filter((appModule) => !special.includes(appModule.to)).map((appModule) => [appModule.to, appModule.label, appModule.icon?.iconName, appModule.group])).toEqual(MENU)
    const moduleAfter = (to: string) => APP_MODULES[APP_MODULES.findIndex((appModule) => appModule.to === to) + 1]
    expect(moduleAfter('/cash')).toMatchObject({ to: '/cash/sessions', label: 'Caja', icon: { iconName: 'wallet' } })
    expect(moduleAfter('/customers')).toMatchObject({ to: '/customers/new', label: 'Nuevo cliente', icon: { iconName: 'user-plus' } })
  })

  describe('sections', () => {
    const ONE: AppModule[] = [
      { to: '/home', label: 'Inicio' },
      { to: '/a', label: 'A', group: 'Vender' }, { to: '/b', label: 'B', group: 'Vender' },
      { to: '/c', label: 'C', group: 'Cobrar' }, { to: '/d', label: 'D', group: 'Cobrar' },
      { to: '/e', label: 'E', group: 'Dinero' },
    ]
    const getSection = (name: string) => screen.getByRole('button', { name })
    const linkTexts = () => within(screen.getByRole('navigation')).getAllByRole('link').map((element) => element.textContent)

    it('opens that of the current screen; one with a single module is a link', () => {
      renderSidebar([], '/a/7', ONE)
      expect(linkTexts()).toEqual(['Inicio', 'A', 'B', 'E'])
      expect(within(screen.getByRole('group', { name: 'Vender' })).getAllByRole('link')).toHaveLength(2)
      expect([getSection('Vender'), getSection('Cobrar')].map((element) => element.getAttribute('aria-expanded'))).toEqual(['true', 'false'])
      expect(screen.queryByRole('button', { name: 'Dinero' })).toBeNull()
    })

    it('opening one closes the other, and it can be closed', async () => {
      renderSidebar([], '/a', ONE)
      await userEvent.click(getSection('Cobrar'))
      expect(linkTexts()).toEqual(['Inicio', 'C', 'D', 'E'])
      await userEvent.click(getSection('Cobrar'))
      expect(linkTexts()).toEqual(['Inicio', 'E'])
    })

    it('going to another screen opens its own', async () => {
      renderSidebar([], '/a', ONE)
      await userEvent.click(getSection('Cobrar'))
      await userEvent.click(screen.getByRole('link', { name: 'D' }))
      expect(linkTexts()).toEqual(['Inicio', 'C', 'D', 'E'])
      expect(activeLinks().map((activeLink) => activeLink.textContent)).toEqual(['D'])
      await userEvent.click(screen.getByRole('link', { name: 'Inicio' }))
      expect(linkTexts()).toEqual(['Inicio', 'E'])
    })

    it('every section of the app has an icon', () => {
      const titles = [...new Set(APP_MODULES.flatMap((appModule) => appModule.group ?? []))]
      const alone = titles.filter((title) => APP_MODULES.filter((appModule) => appModule.group === title).length === 1)
      expect(titles.filter((title) => !GROUP_ICONS[title])).toEqual(alone)
    })
  })

  it('hides the modules without permission', async () => {
    renderSidebar(['MEMBERS_READ'])
    expect(await screen.findByRole('link', { name: 'Empresa y equipo' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Nuevo cliente' })).toBeNull()
    expect(screen.queryByRole('link', { name: 'Mis invitaciones' })).toBeNull()
  })

  it('shows Empresa y equipo with any of its permissions and Nuevo cliente with its own', async () => {
    renderSidebar(['COMPANY_READ', 'CUSTOMERS_CREATE'])
    expect(await screen.findByRole('link', { name: 'Nuevo cliente' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Empresa y equipo' })).toBeTruthy()
  })

  it('without permissions it shows no modules', async () => {
    renderSidebar([])
    await new Promise((resolve) => setTimeout(resolve, 50))
    await waitFor(() => expect(screen.queryByRole('link', { name: 'Empresa y equipo' })).toBeNull())
    expect(screen.queryByRole('link', { name: 'Nuevo cliente' })).toBeNull()
  })

  it('without VITE_FEATURE_SUPPLIERS there is no Proveedores, even with the permission', async () => {
    renderSidebar(['COMPANY_READ', 'SUPPLIERS_READ', 'SUPPLIERS_CREATE'])
    expect(await screen.findByRole('link', { name: 'Empresa y equipo' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Proveedores' })).toBeNull()
  })

  it('with the flag, without SUPPLIERS_READ there is no Proveedores (not with SUPPLIERS_CREATE either)', async () => {
    vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
    renderSidebar(['COMPANY_READ', 'SUPPLIERS_CREATE'])
    expect(await screen.findByRole('link', { name: 'Empresa y equipo' })).toBeTruthy()
    expect(screen.queryByRole('link', { name: 'Proveedores' })).toBeNull()
  })

  it('with the flag and SUPPLIERS_READ (e.g. VIEWER): Proveedores → /suppliers', async () => {
    vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
    renderSidebar(['SUPPLIERS_READ'])
    const link = await screen.findByRole('link', { name: 'Proveedores' })
    expect(link.getAttribute('href')).toBe('/suppliers')
  })

  it('with VITE_FEATURE_CUSTOMERS and CUSTOMERS_READ: Clientes replaces Nuevo cliente', async () => {
    vi.stubEnv('VITE_FEATURE_CUSTOMERS', 'true')
    renderSidebar(['CUSTOMERS_READ', 'CUSTOMERS_CREATE'])
    expect((await screen.findByRole('link', { name: 'Clientes' })).getAttribute('href')).toBe('/customers')
    expect(screen.queryByRole('link', { name: 'Nuevo cliente' })).toBeNull()
  })

  it('Productos y servicios: with the flag and PRODUCTS_READ, after Proveedores; without the flag it does not appear', async () => {
    vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
    vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true')
    renderSidebar(['SUPPLIERS_READ', 'PRODUCTS_READ'], '/suppliers')
    await screen.findByRole('link', { name: 'Productos y servicios' })
    expect(screen.getAllByRole('link').map((element) => element.getAttribute('href')).filter((to) => to !== '/')).toEqual(['/suppliers', '/products'])
    cleanup()
    vi.stubEnv('VITE_FEATURE_PRODUCTS', 'false')
    renderSidebar(['SUPPLIERS_READ', 'PRODUCTS_READ'], '/suppliers')
    await screen.findByRole('link', { name: 'Proveedores' })
    expect(screen.queryByRole('link', { name: 'Productos y servicios' })).toBeNull()
  })

  it('each visible module shows its icon, hidden from screen readers', async () => {
    // Without `useVisible` or permissions: all of them are seen.
    renderSidebar([], '/', APP_MODULES.map(({ to, label, icon }) => ({ to, label, icon })).filter((month) => month.to !== '/cash/sessions'))
    for (const [, name, icon] of MENU) {
      const svg = screen.getByRole('link', { name }).querySelector('svg')
      expect(svg?.getAttribute('data-icon')).toBe(icon)
      expect(svg?.getAttribute('aria-hidden')).toBe('true')
    }
  })

  it('has the logo (SaniGest / POR SANISA) and the fixed footer (SANISA / Administración & Consultoría)', async () => {
    renderSidebar([])
    const brand = screen.getByRole('link', { name: /SaniGest/ })
    expect(brand.textContent).toContain('POR SANISA')
    expect(screen.getByText('SANISA')).toBeTruthy()
    expect(screen.getByText('Administración & Consultoría')).toBeTruthy()
  })

  it('the brand links to the Dashboard; without access to it, to `/`, which leads to the first allowed screen', async () => {
    vi.stubEnv('VITE_FEATURE_DASHBOARD', 'true')
    renderSidebar(['REPORTS_READ', 'COMPANY_READ'])
    await screen.findByRole('link', { name: 'Dashboard' })
    expect(screen.getByRole('link', { name: /SaniGest/ }).getAttribute('href')).toBe('/dashboard')
    cleanup()
    renderSidebar(['COMPANY_READ'])
    await screen.findByRole('link', { name: 'Empresa y equipo' })
    expect(screen.getByRole('link', { name: /SaniGest/ }).getAttribute('href')).toBe('/')
  })

  it('highlights the module by prefix: /suppliers/123/edit → Proveedores', async () => {
    vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
    renderSidebar(['COMPANY_READ', 'SUPPLIERS_READ'], '/suppliers/123/edit')
    const link = await screen.findByRole('link', { name: 'Proveedores' })
    expect(link.getAttribute('aria-current')).toBe('page')
    expect(activeLinks()).toEqual([link])
  })

  it('with /customers and /customers/new visible, only the most specific one is highlighted', async () => {
    const both: AppModule[] = [{ to: '/customers', label: 'Clientes' }, { to: '/customers/new', label: 'Nuevo cliente' }]
    renderSidebar([], '/customers/new', both)
    expect(activeLinks().map((activeLink) => activeLink.textContent)).toEqual(['Nuevo cliente'])
    cleanup()
    renderSidebar([], '/customers/7', both)
    expect(activeLinks().map((activeLink) => activeLink.textContent)).toEqual(['Clientes'])
  })
  it('Compras y gastos: with VITE_FEATURE_PURCHASES and PURCHASES_READ → /purchases', async () => {
    vi.stubEnv('VITE_FEATURE_PURCHASES', 'true')
    renderSidebar(['PURCHASES_READ'])
    const link = await screen.findByRole('link', { name: 'Compras y gastos' })
    expect(link.getAttribute('href')).toBe('/purchases')
  })

  it('Compras y gastos: also with only EXPENSES_READ (accountant)', async () => {
    vi.stubEnv('VITE_FEATURE_PURCHASES', 'true')
    renderSidebar(['EXPENSES_READ'])
    expect(await screen.findByRole('link', { name: 'Compras y gastos' })).toBeTruthy()
  })

  it('Compras y gastos: does not appear without the flag or without PURCHASES_READ', async () => {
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
