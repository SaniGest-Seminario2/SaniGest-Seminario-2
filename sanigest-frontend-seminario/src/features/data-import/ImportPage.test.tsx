// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/app/router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { writeXlsx, XLSX_TYPE } from '@/shared/lib/xlsx/writeXlsx'
import { NOT_XLSX } from '@/shared/lib/xlsx/zip'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { CHOOSE, CHOOSE_ANOTHER, FILE_LABEL, INTERRUPTED } from './ImportPage'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true')
  vi.stubEnv('VITE_FEATURE_CUSTOMERS', 'true')
})
afterEach(() => {
  server.resetHandlers()
  resetProductsMock()
  resetCustomersMock()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const ALL = ['PRODUCTS_READ', 'PRODUCTS_CREATE', 'CUSTOMERS_READ', 'CUSTOMERS_CREATE', 'COMPANY_READ']
type Body = { rows: Record<string, unknown>[]; validateOnly: boolean }

function setup(path: string, permissions = ALL) {
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: null },
    ])),
    ...createProductsHandlers({ latencyMs: 0 }),
    ...createCustomersHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [path] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return router
}

const excel = (headers: string[], ...rows: string[][]) =>
  new File([writeXlsx([{ name: 'Datos', columns: headers.map((header) => ({ header, width: 10 })), rows }])], 'datos.xlsx', { type: XLSX_TYPE })
const choose = async (file: File) => {
  await screen.findByRole('heading', { name: /^Importar/ })
  await userEvent.upload(screen.getByLabelText(FILE_LABEL), file)
}
/** `[fila, …, resultado]` de la tabla de revisión. */
const reviewed = async () => (await within(await screen.findByRole('table', { name: 'Contenido del archivo' })).findAllByRole('row'))
  .slice(1).map((row) => within(row).getAllByRole('cell')).map((cells) => [cells[0].textContent, cells.at(-1)?.textContent])

describe('importar artículos', () => {
  it('se llega desde el listado; revisa, registra lo nuevo y repetirlo no duplica', async () => {
    const router = setup('/products')
    await userEvent.click(await screen.findByRole('link', { name: 'Importar desde Excel' }))
    const file = excel(['Nombre', 'Código', 'Precio', 'Proveedor'], ['Grapadora', 'GRA-1', '350'], ['Papel bond A4', '', '350'], ['Regla', 'GRA-1', '50'], ['Lápiz', '', 'gratis'])
    await choose(file)

    expect(await reviewed()).toEqual([
      ['4', 'Código (SKU): Está repetido: es igual al de la fila 2'],
      ['5', expect.stringContaining('Precio sin ITBIS: ')],
      ['2', 'Por registrar'], ['3', 'Ya existe'],
    ])
    expect(screen.getByText(/No reconocimos estas columnas/).textContent).toContain('Proveedor')
    await userEvent.click(screen.getByRole('button', { name: 'Importar 1 artículo' }))
    expect((await screen.findByText('Se registró 1 artículo.')).textContent).toBeTruthy()
    expect(screen.getByText(/Quedaron 2 filas con errores/)).toBeTruthy()

    await choose(file)
    expect((await reviewed()).at(-2)).toEqual(['2', 'Ya existe'])
    expect(screen.queryByRole('button', { name: /^Importar \d/ })).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: 'Cancelar' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/products'))
    expect(await screen.findByText('32')).toBeTruthy()
  })

  it('exige el permiso del alta', async () => {
    setup('/products/import', ['PRODUCTS_READ', 'COMPANY_READ'])
    await waitFor(() => expect(screen.queryByRole('heading', { name: /acceso/i })).toBeTruthy())
    expect(screen.queryByLabelText(FILE_LABEL)).toBeNull()
  })
})

describe('importar clientes', () => {
  it('muestra en su fila lo que rechaza el servidor y comprueba el resto', async () => {
    const bodies: Body[] = []
    setup('/customers/import')
    server.use(http.post(apiUrl('/companies/1/customers/import'), async ({ request }) => {
      const body = await request.json() as Body
      bodies.push(body)
      const bad = body.rows.findIndex((row) => row.fullName === 'Malo')
      return bad < 0 ? ok({ newCount: 1, existingRows: [1] }) : fail(400, 'Error de validación', `rows[${bad}].taxId: No vale; rows[${bad}].email: Tampoco`)
    }))
    await choose(excel(['Nombre'], ['Ana'], ['Malo'], ['Luis']))
    expect(await reviewed()).toEqual([
      ['3', 'Cédula o RNC: No valeCorreo electrónico: Tampoco'], ['2', 'Por registrar'], ['4', 'Ya existe'],
    ])
    expect(bodies.map((b) => [b.rows.length, b.validateOnly])).toEqual([[3, true], [2, true]])
  })

  it('si se interrumpe, avisa y se puede completar', async () => {
    let failing = true
    setup('/customers/import')
    server.use(http.post(apiUrl('/companies/1/customers/import'), async ({ request }) => {
      const { validateOnly } = await request.json() as Body
      return !validateOnly && failing ? fail(503) : ok({ newCount: 1, existingRows: [] })
    }))
    await choose(excel(['Nombre'], ['Ana']))
    const confirm = await screen.findByRole('button', { name: 'Importar 1 cliente' })
    await userEvent.click(confirm)
    expect((await screen.findByRole('alert')).textContent).toContain(INTERRUPTED)
    failing = false
    await userEvent.click(screen.getByRole('button', { name: 'Importar 1 cliente' }))
    expect(await screen.findByText('Se registró 1 cliente.')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Ver clientes' })).toBeTruthy()
    expect(screen.getByRole('button', { name: CHOOSE_ANOTHER })).toBeTruthy()
  })

  it('un archivo que no es de Excel no llega al servidor', async () => {
    setup('/customers/import')
    await choose(new File(['Nombre;RNC'], 'datos.xlsx', { type: XLSX_TYPE }))
    expect((await screen.findByRole('alert')).textContent).toBe(NOT_XLSX)
    expect(screen.getByRole('button', { name: CHOOSE })).toBeTruthy()
  })
})
