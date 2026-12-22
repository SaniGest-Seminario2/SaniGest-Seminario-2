// @vitest-environment jsdom
import { cleanup, render, screen, waitFor } from '@testing-library/react'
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

const activeLinks = () => screen.getAllByRole('link').filter((a) => a.getAttribute('aria-current') === 'page')

describe('Sidebar', () => {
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
    vi.stubEnv('VITE_FEATURE_CUSTOMERS', 'true')
    vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
    vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true')
    renderSidebar(['COMPANY_READ', 'CUSTOMERS_READ', 'SUPPLIERS_READ', 'PRODUCTS_READ'])
    await screen.findByRole('link', { name: 'Productos y servicios' })
    const icons: Record<string, string> = {
      'Empresa y equipo': 'building', Clientes: 'users', Proveedores: 'truck', 'Productos y servicios': 'box',
    }
    for (const [name, icon] of Object.entries(icons)) {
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
