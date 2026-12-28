// @vitest-environment jsdom
import { render, screen, within } from '@testing-library/react'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { MemoryRouter } from 'react-router'
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { Header } from './Header'
import { APP_MODULES } from './modules'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => { server.resetHandlers(); vi.unstubAllEnvs() })
afterAll(() => server.close())

function renderHeader(path = '/team/company', permissions = ['COMPANY_READ']) {
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Martínez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([{
      companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: null,
    }])),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  render(
    <Provider store={store}>
      <MemoryRouter initialEntries={[path]}>
        <Header modules={APP_MODULES} sidebarId="menu" menuOpen={false} onToggleMenu={() => {}} />
      </MemoryRouter>
    </Provider>,
  )
}

describe('Header', () => {
  it('muestra el módulo actual, la empresa y el usuario con el rol de la empresa activa', async () => {
    renderHeader()
    expect(screen.getByRole('navigation', { name: 'Ruta' }).textContent).toBe('Empresa y equipo')
    expect(document.title).toBe('Empresa y equipo · SaniGest')
    expect(await screen.findByText('Administrador')).toBeTruthy()
    expect(await screen.findByText('Ana Martínez')).toBeTruthy()
    expect(screen.getByText('AM')).toBeTruthy()
    expect(((await screen.findByLabelText('Empresa')) as HTMLSelectElement).value).toBe('1')
  })

  it.each(['/cash', '/cash/sessions'])('el título de %s es el texto del menú: Caja y cobros', async (path) => {
    renderHeader(path)
    expect(screen.getByText('Caja y cobros')).toBeTruthy()
    await screen.findByText('Ana Martínez')
  })

  it('dentro de un módulo, la ruta lleva a su listado y nombra la pantalla actual', async () => {
    vi.stubEnv('VITE_FEATURE_CUSTOMERS', 'true')
    renderHeader('/customers/7/edit', ['CUSTOMERS_READ'])
    const trail = within(screen.getByRole('navigation', { name: 'Ruta' }))
    expect((await trail.findByRole('link', { name: 'Clientes' })).getAttribute('href')).toBe('/customers')
    expect(trail.getByRole('link', { name: 'Detalle' }).getAttribute('href')).toBe('/customers/7')
    expect(trail.getByText('Editar').getAttribute('aria-current')).toBe('page')
    expect(document.title).toBe('Editar · Clientes · SaniGest')
  })

  it('sin permiso para el listado, el módulo es solo texto', async () => {
    vi.stubEnv('VITE_FEATURE_CUSTOMERS', 'true')
    renderHeader('/customers/new', ['CUSTOMERS_CREATE'])
    await screen.findByText('Ana Martínez')
    const trail = within(screen.getByRole('navigation', { name: 'Ruta' }))
    expect(trail.getByText('Clientes')).toBeTruthy()
    expect(trail.queryByRole('link')).toBeNull()
  })

  it('no muestra la campana de notificaciones', async () => {
    renderHeader()
    await screen.findByText('Ana Martínez')
    expect(screen.queryByRole('button', { name: /notificaci/i })).toBeNull()
  })
})
