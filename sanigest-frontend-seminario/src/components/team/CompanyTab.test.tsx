// @vitest-environment jsdom
import { render, screen } from '@testing-library/react'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { apiUrl, ok, server } from '@/test/server'
import { CompanyTab } from './CompanyTab'
import { TeamPage } from '@/pages/team/TeamPage'
import { company, mockActorBackend, renderAt } from '@/test/renderTeam'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

describe('CompanyTab', () => {
  it('shows "Empresa activa", without "Editar empresa", and the data in the mockup order', async () => {
    mockActorBackend('ADMIN', ['COMPANY_READ'])
    server.use(http.get(apiUrl('/companies/:id'), () => ok({ ...company, email: 'info@sol.do' })))
    renderAt('/team/company', '/team/company', <CompanyTab />)
    expect(await screen.findByRole('heading', { name: 'Ferretería Sol' })).toBeTruthy()
    expect(screen.getByText('Empresa activa')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Editar empresa' })).toBeNull()
    expect(screen.getAllByRole('term').map((dt) => dt.textContent)).toEqual([
      'Razón social', 'RNC', 'Actividad económica', 'Moneda', 'Dirección', 'Correo', 'País', 'Provincia', 'Municipio', 'Tipo de empresa',
    ])
    const values = screen.getAllByRole('definition').map((dd) => dd.textContent)
    expect(values.slice(0, 2)).toEqual(['Ferretería Sol SRL', '131-23456-7'])
    expect(values[3]).toBe('DOP — Peso dominicano')
    expect(values[4]).toBe('Sin datos')
    expect(values[5]).toBe('info@sol.do')
  })
})

describe('TeamPage', () => {
  it('names the tabs "Mi empresa" and "Usuarios"', async () => {
    mockActorBackend('ADMIN', ['COMPANY_READ', 'MEMBERS_READ'])
    const store = makeStore()
    store.dispatch(tokenReceived('t'))
    store.dispatch(companySelected(1))
    const router = createMemoryRouter(
      [{ path: '/team', element: <TeamPage />, children: [{ path: 'company', element: null }] }],
      { initialEntries: ['/team/company'] },
    )
    render(<Provider store={store}><RouterProvider router={router} /></Provider>)
    expect(await screen.findByRole('tab', { name: 'Mi empresa' })).toBeTruthy()
    expect(screen.getByRole('tab', { name: 'Usuarios' })).toBeTruthy()
    expect(screen.getAllByRole('tab')).toHaveLength(2)
  })
})
