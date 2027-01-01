// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createPayablesHandlers, resetPayablesMock } from '@/mocks/payables'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { createReceivablesHandlers, resetReceivablesMock } from '@/mocks/receivables'
import { createSuppliersHandlers, resetSuppliersMock } from '@/mocks/suppliers'
import { DELETE_OPENING } from '@/constants/sharedLedger'
import { IMPORT_OPENING } from '@/services/shared-ledger/openingBalance'
import { writeXlsx, XLSX_TYPE } from '@/shared/lib/xlsx/writeXlsx'
import { NOT_XLSX } from '@/shared/lib/xlsx/zip'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { CHOOSE, CHOOSE_ANOTHER, FILE_LABEL, INTERRUPTED } from '@/constants/dataImport'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true')
  vi.stubEnv('VITE_FEATURE_CUSTOMERS', 'true')
  vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
  vi.stubEnv('VITE_FEATURE_RECEIVABLES', 'true')
  vi.stubEnv('VITE_FEATURE_PAYABLES', 'true')
  vi.stubEnv('VITE_MOCK_RECEIVABLES', 'false')
  vi.stubEnv('VITE_MOCK_PAYABLES', 'false')
})
afterEach(() => {
  server.resetHandlers()
  resetProductsMock()
  resetCustomersMock()
  resetReceivablesMock()
  resetPayablesMock()
  resetSuppliersMock()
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
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    ...createProductsHandlers({ latencyMs: 0 }),
    ...createCustomersHandlers({ latencyMs: 0 }),
    ...createReceivablesHandlers({ latencyMs: 0 }),
    ...createPayablesHandlers({ latencyMs: 0 }),
    ...createSuppliersHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [path] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return router
}

const createExcelFile = (headers: string[], ...rows: string[][]) =>
  new File([writeXlsx([{ name: 'Datos', columns: headers.map((header) => ({ header, width: 10 })), rows }])], 'datos.xlsx', { type: XLSX_TYPE })
const chooseFile = async (file: File) => {
  await screen.findByRole('heading', { name: /^Importar/ })
  await userEvent.upload(await screen.findByLabelText(FILE_LABEL), file)
}
/** `[row, …, result]` of the review table. */
const readReviewedRows = async () => (await within(await screen.findByRole('table', { name: 'Contenido del archivo' })).findAllByRole('row'))
  .slice(1).map((row) => within(row).getAllByRole('cell')).map((cells) => [cells[0].textContent, cells.at(-1)?.textContent])

describe('import items', () => {
  it('reached from the list; reviews, registers what is new and repeating it does not duplicate', async () => {
    const router = setup('/products')
    await userEvent.click(await screen.findByRole('link', { name: 'Importar desde Excel' }))
    const file = createExcelFile(['Nombre', 'Código', 'Precio', 'Proveedor'], ['Grapadora', 'GRA-1', '350'], ['Papel bond A4', '', '350'], ['Regla', 'GRA-1', '50'], ['Lápiz', '', 'gratis'])
    await chooseFile(file)

    expect(await readReviewedRows()).toEqual([
      ['4', 'Código (SKU): Está repetido: es igual al de la fila 2'],
      ['5', expect.stringContaining('Precio sin ITBIS: ')],
      ['2', 'Por registrar'], ['3', 'Ya existe'],
    ])
    expect(screen.getByText(/No reconocimos estas columnas/).textContent).toContain('Proveedor')
    await userEvent.click(screen.getByRole('button', { name: 'Importar 1 artículo' }))
    expect((await screen.findByText('Se registró 1 artículo.')).textContent).toBeTruthy()
    expect(screen.getByText(/Quedaron 2 filas con errores/)).toBeTruthy()

    await chooseFile(file)
    expect((await readReviewedRows()).at(-2)).toEqual(['2', 'Ya existe'])
    expect(screen.queryByRole('button', { name: /^Importar \d/ })).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: 'Cancelar' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/products'))
    expect(await screen.findByText('32')).toBeTruthy()
  })

  it('requires the creation permission', async () => {
    setup('/products/import', ['PRODUCTS_READ', 'COMPANY_READ'])
    await waitFor(() => expect(screen.queryByRole('heading', { name: /acceso/i })).toBeTruthy())
    expect(screen.queryByLabelText(FILE_LABEL)).toBeNull()
  })
})

describe('import customers', () => {
  it('shows in its row what the server rejects and checks the rest', async () => {
    const bodies: Body[] = []
    setup('/customers/import')
    server.use(http.post(apiUrl('/companies/1/customers/import'), async ({ request }) => {
      const body = await request.json() as Body
      bodies.push(body)
      const bad = body.rows.findIndex((row) => row.fullName === 'Malo')
      return bad < 0 ? ok({ newCount: 1, existingRows: [1] }) : fail(400, 'Error de validación', `rows[${bad}].taxId: No vale; rows[${bad}].email: Tampoco`)
    }))
    await chooseFile(createExcelFile(['Nombre'], ['Ana'], ['Malo'], ['Luis']))
    expect(await readReviewedRows()).toEqual([
      ['3', 'Cédula o RNC: No valeCorreo electrónico: Tampoco'], ['2', 'Por registrar'], ['4', 'Ya existe'],
    ])
    expect(bodies.map((body) => [body.rows.length, body.validateOnly])).toEqual([[3, true], [2, true]])
  })

  it('if interrupted, it warns and can be completed', async () => {
    let failing = true
    setup('/customers/import')
    server.use(http.post(apiUrl('/companies/1/customers/import'), async ({ request }) => {
      const { validateOnly } = await request.json() as Body
      return !validateOnly && failing ? fail(503) : ok({ newCount: 1, existingRows: [] })
    }))
    await chooseFile(createExcelFile(['Nombre'], ['Ana']))
    const confirm = await screen.findByRole('button', { name: 'Importar 1 cliente' })
    await userEvent.click(confirm)
    expect((await screen.findByRole('alert')).textContent).toContain(INTERRUPTED)
    failing = false
    await userEvent.click(screen.getByRole('button', { name: 'Importar 1 cliente' }))
    expect(await screen.findByText('Se registró 1 cliente.')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Ver clientes' })).toBeTruthy()
    expect(screen.getByRole('button', { name: CHOOSE_ANOTHER })).toBeTruthy()
  })

  it('a file that is not Excel does not reach the server', async () => {
    setup('/customers/import')
    await chooseFile(new File(['Nombre;RNC'], 'datos.xlsx', { type: XLSX_TYPE }))
    expect((await screen.findByRole('alert')).textContent).toBe(NOT_XLSX)
    expect(screen.getByRole('button', { name: CHOOSE })).toBeTruthy()
  })
})

describe('import suppliers', () => {
  const SUPPLIERS = ['SUPPLIERS_READ', 'SUPPLIERS_CREATE', 'COMPANY_READ']

  it('from the list to the file: registers what is new and the supplier appears in the list', async () => {
    setup('/suppliers', SUPPLIERS)
    await userEvent.click(await screen.findByRole('link', { name: 'Importar desde Excel' }))
    const file = createExcelFile(['Suplidor', 'RNC', 'Condición'], ['Abanicos del Este', '401007551', ''], ['Repetido', '401-00755-1', ''], ['Sin RNC', '', ''], ['Fiador', '113918205', 'Crédito'])
    await chooseFile(file)
    expect(await readReviewedRows()).toEqual([
      ['3', 'RNC o cédula: Está repetido: es igual al de la fila 2'], ['4', 'RNC o cédula: Es obligatorio'],
      ['5', expect.stringMatching(/Teléfono: .*Plazo de crédito: |Plazo de crédito: .*Teléfono: /)], ['2', 'Por registrar'],
    ])
    await userEvent.click(screen.getByRole('button', { name: 'Importar 1 proveedor' }))
    await screen.findByText('Se registró 1 proveedor.')
    await userEvent.click(screen.getByRole('link', { name: 'Ver proveedores' }))
    expect(await screen.findByText('Abanicos del Este')).toBeTruthy()
  })

  it('without the registration permission it is neither offered nor opened', async () => {
    const router = setup('/suppliers', ['SUPPLIERS_READ', 'COMPANY_READ'])
    await screen.findByText(/^Mostrando/)
    expect(screen.queryByRole('link', { name: 'Importar desde Excel' })).toBeNull()
    await router.navigate('/suppliers/import')
    await waitFor(() => expect(screen.queryByRole('heading', { name: /acceso/i })).toBeTruthy())
    expect(screen.queryByLabelText(FILE_LABEL)).toBeNull()
  })
})

describe('import opening balances', () => {
  const RECEIVABLES = ['RECEIVABLES_READ', 'RECEIVABLES_MANAGE', 'CUSTOMERS_READ', 'PAYMENTS_READ', 'INVOICES_READ', 'COMPANY_READ']
  const PAYABLES = ['PAYABLES_READ', 'PAYABLES_MANAGE', 'SUPPLIERS_READ', 'PURCHASES_READ', 'EXPENSES_READ', 'COMPANY_READ']

  it('receivable: from the list to the file, shows the Excel dates and the balance stays as opening until deleted', async () => {
    const router = setup('/receivables', RECEIVABLES)
    await userEvent.click(await screen.findByRole('link', { name: IMPORT_OPENING }))
    await chooseFile(createExcelFile(['Cliente', 'Factura', 'Fecha', 'Saldo'], ['Ana Pérez 1', 'V-77', '45356', '1500'], ['Nadie', 'V-78', '05/03/2024', '10']))
    expect(await readReviewedRows()).toEqual([['3', 'Cliente: No está registrado. Regístralo antes'], ['2', 'Por registrar']])
    expect(screen.getAllByText('05/03/2024')).toHaveLength(2)
    await userEvent.click(screen.getByRole('button', { name: 'Importar 1 saldo por cobrar' }))
    await screen.findByText('Se registró 1 saldo por cobrar.')
    await userEvent.click(screen.getByRole('link', { name: 'Ver saldos por cobrar' }))

    const row = (await screen.findByText('V-77')).closest('tr') as HTMLElement
    expect(within(row).getByText('Saldo inicial')).toBeTruthy()
    expect(within(row).queryByRole('link', { name: 'V-77' })).toBeNull()
    await userEvent.click(within(row).getByRole('link', { name: 'Ver detalle' }))
    await screen.findByRole('heading', { name: 'V-77 · Ana Pérez 1' })
    expect(screen.queryByText('Ver factura')).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: DELETE_OPENING }))
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Eliminar' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/receivables'))
    await screen.findByText('Mostrando 10 de 13 registros')
    expect(screen.queryByText('V-77')).toBeNull()
  })

  it('payable: the concept is "Saldo inicial"; with payments made in another session it is not deleted', async () => {
    setup('/payables/import', PAYABLES)
    await chooseFile(createExcelFile(['Proveedor', 'Tipo', 'Factura', 'Fecha', 'Saldo'], ['OfiCentro Dominicana', 'Servicio', 'Z-9', '05/03/2024', '1500']))
    await userEvent.click(await screen.findByRole('button', { name: 'Importar 1 saldo por pagar' }))
    await userEvent.click(await screen.findByRole('link', { name: 'Ver saldos por pagar' }))
    const row = (await screen.findByText('Z-9')).closest('tr') as HTMLElement
    expect(within(row).getByText('Saldo inicial')).toBeTruthy()
    await userEvent.click(within(row).getByRole('link', { name: 'Ver detalle' }))
    server.use(http.delete(apiUrl('/companies/1/payables/opening-balances/:id'), () => fail(409)))
    await userEvent.click(await screen.findByRole('button', { name: DELETE_OPENING }))
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Eliminar' }))
    expect(await screen.findByText('Ya tiene pagos registrados y no se puede eliminar.')).toBeTruthy()
  })

  it.each([
    ['/receivables', RECEIVABLES.filter((part) => part !== 'RECEIVABLES_MANAGE')], ['/receivables', RECEIVABLES.filter((part) => part !== 'CUSTOMERS_READ')],
    ['/payables', PAYABLES.filter((part) => part !== 'PAYABLES_MANAGE')],
  ])('%s: without permission it is neither offered nor opened', async (path, permissions) => {
    const router = setup(path, permissions)
    await screen.findByText(/^Mostrando/)
    expect(screen.queryByRole('link', { name: IMPORT_OPENING })).toBeNull()
    await router.navigate(`${path}/import`)
    await waitFor(() => expect(screen.queryByRole('heading', { name: /acceso/i })).toBeTruthy())
    expect(screen.queryByLabelText(FILE_LABEL)).toBeNull()
  })
})
