// @vitest-environment jsdom
import { render, screen } from '@testing-library/react'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { MemoryRouter } from 'react-router'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { Header } from './Header'
import { APP_MODULES } from './modules'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

function renderHeader(path = '/team/company') {
  server.use(
    permissionsHandler({ 1: ['COMPANY_READ'] }),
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
    expect(screen.getByText('MÓDULO ACTUAL')).toBeTruthy()
    expect(screen.getByText('Empresa y equipo')).toBeTruthy()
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

  it('no muestra la campana de notificaciones', async () => {
    renderHeader()
    await screen.findByText('Ana Martínez')
    expect(screen.queryByRole('button', { name: /notificaci/i })).toBeNull()
  })
})
