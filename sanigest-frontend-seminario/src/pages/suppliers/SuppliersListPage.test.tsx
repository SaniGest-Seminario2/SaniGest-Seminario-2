// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { createSuppliersHandlers, resetSuppliersMock } from '@/mocks/suppliers'
import { apiUrl, fail, ok, server } from '@/test/server'
import { SuppliersRoute } from './NewSupplierPage'
import { EditSupplierRoute } from './EditSupplierPage'
import { SupplierDetailRoute } from './SupplierDetailPage'
import { SuppliersListRoute } from './SuppliersListPage'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true'))
afterEach(() => { server.resetHandlers(); resetSuppliersMock(); vi.unstubAllEnvs() })
afterAll(() => server.close())

const FULL_ACCESS = ['SUPPLIERS_READ', 'SUPPLIERS_CREATE', 'SUPPLIERS_UPDATE']

/** Mock without latency; it stores the parameters of each GET to check what was requested from the server. */
function useMock(permissions: string[] = FULL_ACCESS) {
  const requests: URLSearchParams[] = []
  server.use(
    http.get(apiUrl('/companies/:id/permissions/me'), () => ok({ companyId: 1, membershipId: 'm-1', role: 'ADMIN', permissions })),
    http.get(apiUrl('/companies/:id/suppliers'), ({ request }) => { requests.push(new URL(request.url).searchParams) }),
    ...createSuppliersHandlers({ latencyMs: 0 }),
  )
  return requests
}

function renderAt(url = '/suppliers') {
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter([
    { path: '/', element: <p>Inicio</p> },
    { path: '/suppliers', element: <SuppliersListRoute /> },
    { path: '/suppliers/new', element: <SuppliersRoute /> },
    { path: '/suppliers/:supplierId', element: <SupplierDetailRoute /> },
    { path: '/suppliers/:supplierId/edit', element: <EditSupplierRoute /> },
  ], { initialEntries: [url] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return router
}

const findTable = () => screen.findByRole('table')
const getSearch = () => screen.getByRole('searchbox', { name: 'Buscar registros' })
const rowOf = async (name: string) => (await screen.findByRole('cell', { name })).closest('tr') as HTMLElement

describe('SuppliersListPage', () => {
  it('header, columns in the mockup order, balance in RD$ and "—" where empty', async () => {
    useMock()
    server.use(http.get(apiUrl('/companies/:id/suppliers'), () => ok({
      items: [
        { id: 'a', name: 'OfiCentro Dominicana', taxId: null, contactName: 'Laura Méndez', phone: '(809) 555-0118', category: null, paymentTerm: 'CASH', status: 'ACTIVE', outstandingBalance: '21450.00' },
        { id: 'b', name: 'Sin datos', taxId: null, contactName: null, phone: '', category: null, paymentTerm: 'CASH', status: 'ACTIVE', outstandingBalance: null },
      ],
      page: 0, size: 20, totalElements: 2, totalPages: 1,
    })))
    renderAt()
    await findTable()
    expect(screen.getByRole('heading', { level: 1, name: 'Proveedores' })).toBeTruthy()
    expect(screen.getByText('Consulta la información de proveedores.')).toBeTruthy()
    expect(screen.getAllByRole('columnheader').map((th) => th.textContent))
      .toEqual(['Proveedor', 'Contacto', 'Teléfono', 'Balance pendiente', 'Acciones'])
    expect(within(await rowOf('OfiCentro Dominicana')).getAllByRole('cell').slice(0, 4).map((td) => td.textContent))
      .toEqual(['OfiCentro Dominicana', 'Laura Méndez', '(809) 555-0118', 'RD$ 21,450.00'])
    expect(within(await rowOf('Sin datos')).getAllByRole('cell').slice(1, 4).map((td) => td.textContent)).toEqual(['—', '—', '—'])
    expect(screen.getByText('Mostrando 2 registros')).toBeTruthy()
    expect(screen.queryByRole('navigation', { name: 'Paginación' })).toBeNull()
    expect(screen.getByRole('combobox', { name: 'Filtrar registros' }).textContent).toBe('TodosActivoInactivo')
  })

  it('the search waits until typing stops: a single request with q', async () => {
    const requests = useMock()
    renderAt()
    await findTable()
    await userEvent.type(getSearch(), 'oficentro')
    expect(await rowOf('OfiCentro Dominicana')).toBeTruthy()
    await waitFor(() => expect(screen.queryByRole('cell', { name: 'Comercial La Duarte' })).toBeNull())
    const withQ = requests.filter((request) => request.has('q'))
    expect(withQ).toHaveLength(1)
    expect(Object.fromEntries(withQ[0])).toEqual({ q: 'oficentro', size: '10' })
  })

  it('the status filter queries the server and goes back to the first page', async () => {
    const requests = useMock()
    const router = renderAt('/suppliers?page=1')
    await findTable()
    await userEvent.selectOptions(screen.getByRole('combobox', { name: 'Filtrar registros' }), 'INACTIVE')
    await waitFor(() => expect(requests.at(-1)?.get('status')).toBe('INACTIVE'))
    expect(requests.at(-1)?.has('page')).toBe(false)
    expect(router.state.location.search).toBe('?status=INACTIVE')
  })

  it('paginates with Anterior/Siguiente only if there is more than one page', async () => {
    const requests = useMock()
    renderAt()
    expect(await screen.findByText('Mostrando 10 registros')).toBeTruthy()
    const nextButton = () => within(screen.getByRole('navigation', { name: 'Paginación' })).getByRole<HTMLButtonElement>('button', { name: 'Siguiente' })
    await userEvent.click(nextButton())
    await waitFor(() => expect(requests.at(-1)?.get('page')).toBe('1'))
    await waitFor(() => expect(nextButton().disabled).toBe(false))
    await userEvent.click(nextButton())
    await waitFor(() => expect(requests.at(-1)?.get('page')).toBe('2'))
    expect(await screen.findByText('Mostrando 8 registros')).toBeTruthy()
  })

  it('empty: "No hay proveedores para mostrar."', async () => {
    useMock()
    server.use(http.get(apiUrl('/companies/:id/suppliers'), () => ok({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })))
    renderAt()
    expect(await screen.findByText('No hay proveedores para mostrar.')).toBeTruthy()
  })

  it('with filters and without matches: "No hay resultados."', async () => {
    useMock()
    renderAt('/suppliers?q=zzzz')
    expect(await screen.findByText('No hay resultados.')).toBeTruthy()
    expect((getSearch() as HTMLInputElement).value).toBe('zzzz')
  })

  it('with only SUPPLIERS_READ there is no "+ Nuevo proveedor" or "Editar"; "Ver ficha" there is', async () => {
    useMock(['SUPPLIERS_READ'])
    renderAt()
    const row = await rowOf('Comercial La Duarte')
    expect(within(row).getByRole('link', { name: 'Ver ficha' })).toBeTruthy()
    expect(within(row).queryByRole('link', { name: 'Editar' })).toBeNull()
    expect(screen.queryByRole('link', { name: '+ Nuevo proveedor' })).toBeNull()
  })

  it('with all the permissions: "+ Nuevo proveedor", "Editar" and "Ver ficha", which opens the detail page', async () => {
    useMock()
    const router = renderAt()
    expect((await screen.findByRole('link', { name: '+ Nuevo proveedor' })).getAttribute('href')).toBe('/suppliers/new')
    const row = await rowOf('Comercial La Duarte')
    const edit = within(row).getByRole('link', { name: 'Editar' })
    expect(edit.getAttribute('href')).toMatch(/^\/suppliers\/[^/]+\/edit$/)
    await userEvent.click(within(row).getByRole('link', { name: 'Ver ficha' }))
    expect(await screen.findByRole('heading', { level: 2, name: 'Comercial La Duarte' })).toBeTruthy()
    expect(router.state.location.pathname).toMatch(/^\/suppliers\/[^/]+$/)
    await userEvent.click(screen.getByRole('link', { name: 'Volver al listado' }))
    expect(await findTable()).toBeTruthy()
  })

  it('without SUPPLIERS_READ: no access, without querying the list', async () => {
    const requests = useMock(['SUPPLIERS_CREATE'])
    renderAt()
    expect(await screen.findByText(/No tienes acceso|Sin acceso/i)).toBeTruthy()
    expect(requests).toHaveLength(0)
  })

  it('404: the list is not available yet; Reintentar queries again', async () => {
    useMock()
    let calls = 0
    server.use(http.get(apiUrl('/companies/:id/suppliers'), () => { calls++; return fail(404, 'No encontrado') }))
    renderAt()
    expect((await screen.findByRole('alert')).textContent).toContain('El listado de proveedores no está disponible en este momento.')
    await userEvent.click(screen.getByRole('button', { name: 'Reintentar' }))
    await waitFor(() => expect(calls).toBe(2))
  })
})

describe('creation → list flow', () => {
  it('register, "Ver proveedores" and the new supplier appears in the list', async () => {
    useMock()
    const router = renderAt()
    await userEvent.click(await screen.findByRole('link', { name: '+ Nuevo proveedor' }))
    await userEvent.type(await screen.findByLabelText(/^Nombre comercial o razón social/), 'Zeta Proveedora')
    await userEvent.type(screen.getByLabelText(/^RNC o cédula/), '401007551')
    await userEvent.selectOptions(screen.getByLabelText(/^Categoría principal/), 'MAINTENANCE')
    await userEvent.click(screen.getByRole('button', { name: 'Guardar proveedor' }))
    expect(await screen.findByText('Proveedor registrado correctamente')).toBeTruthy()
    await userEvent.click(screen.getByRole('link', { name: 'Ver proveedores' }))
    expect(router.state.location.pathname).toBe('/suppliers')
    await findTable()
    await userEvent.type(getSearch(), 'zeta')
    const row = await rowOf('Zeta Proveedora')
    expect(within(row).getAllByRole('cell').slice(1, 4).map((td) => td.textContent)).toEqual(['—', '—', '—'])
  })

  it('"Cancelar" in the creation form goes back to the list with its filters', async () => {
    useMock()
    const router = renderAt('/suppliers?status=INACTIVE')
    await userEvent.click(await screen.findByRole('link', { name: '+ Nuevo proveedor' }))
    await screen.findByLabelText(/^Nombre comercial o razón social/)
    await userEvent.click(screen.getByRole('button', { name: 'Cancelar' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/suppliers'))
    expect(router.state.location.search).toBe('?status=INACTIVE')
  })
})
