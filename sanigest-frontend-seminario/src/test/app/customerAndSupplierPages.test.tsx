// @vitest-environment jsdom
import { act, cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider, type InitialEntry } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { tokenReceived } from '@/store/slices/authSlice'
import { selectActiveCompanyId, companySelected } from '@/store/slices/activeCompanySlice'
import { customersApi } from '@/apis/customers/customersApi'
import { NO_RECEIVABLES_ACCESS, NO_SALES_ACCESS } from '@/constants/customers'
import { NO_PAYMENTS_ACCESS } from '@/constants/receivables'
import { suppliersApi } from '@/apis/suppliers/suppliersApi'
import { createCustomersHandlers, resetCustomersMock } from '@/mocks/customers'
import { createReceivablesHandlers, resetReceivablesMock } from '@/mocks/receivables'
import { createSuppliersHandlers, resetSuppliersMock } from '@/mocks/suppliers'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'

/**
 * Record and edit of customers and suppliers on the application's real routes, with their menu and the company
 * selector (everything but SessionGate). What both modules have in common is tested twice with the same cases.
 */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_CUSTOMERS', 'true')
  vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true')
})
afterEach(() => {
  server.resetHandlers()
  resetCustomersMock()
  resetSuppliersMock()
  resetReceivablesMock()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const customerIdAt = (index: number, company = 1) => `00000000-0000-4000-9000-${String(company).padStart(4, '0')}${String(index).padStart(8, '0')}`
const supplierIdAt = (index: number, company = 1) => `00000000-0000-4000-8000-${String(company).padStart(4, '0')}${String(index).padStart(8, '0')}`

const MODULES = [
  {
    resource: 'customers', permission: 'CUSTOMERS', title: 'Clientes', editTitle: 'Editar cliente', newTitle: 'Nuevo cliente',
    id: customerIdAt(0), name: 'Sarai Rodríguez', nameField: /^Nombre completo/, taxIdField: /^Cédula o RNC/,
    phoneField: /^Teléfono principal/, nameKey: 'fullName', phoneKey: 'primaryPhone', detailHeading: 'Sarai Rodríguez',
    empty: 'Sin información', notFound: 'Este cliente no existe o ya no está disponible.',
  },
  {
    resource: 'suppliers', permission: 'SUPPLIERS', title: 'Proveedores', editTitle: 'Editar proveedor', newTitle: 'Nuevo proveedor',
    id: supplierIdAt(0), name: 'OfiCentro Dominicana', nameField: /^Nombre comercial o razón social/, taxIdField: /^RNC o cédula/,
    phoneField: /^Teléfono/, nameKey: 'name', phoneKey: 'phone', detailHeading: 'OfiCentro Dominicana',
    empty: 'No registrado', notFound: 'Este proveedor no existe o ya no está disponible.',
  },
] as const

const ALL = ['READ', 'CREATE', 'UPDATE'].flatMap((action) => [`CUSTOMERS_${action}`, `SUPPLIERS_${action}`]).concat('COMPANY_READ')

function setup(entry: InitialEntry, { permissions = ALL, latencyMs = 0 } = {}) {
  const puts: Record<string, unknown>[] = []
  server.use(
    permissionsHandler({ 1: permissions, 2: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([1, 2].map((companyId) => ({
      companyId, companyName: `Empresa ${companyId}`, membershipId: `m-${companyId}`, role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z',
    })))),
    http.put(apiUrl('/companies/:companyId/:resource/:id'), async ({ request }) => {
      puts.push(await request.clone().json() as Record<string, unknown>)
    }),
    ...createCustomersHandlers({ latencyMs }),
    ...createSuppliersHandlers({ latencyMs }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, store, puts }
}

/** Another user saves the record while the form is open. */
async function editElsewhere(path: string, changes: Record<string, unknown>) {
  const headers = { Authorization: 'Bearer otro', 'Content-Type': 'application/json' }
  const { data } = await (await fetch(apiUrl(path), { headers })).json() as { data: Record<string, unknown> }
  const editable = Object.fromEntries(Object.entries(data).filter(([key, value]) => value !== null
    && !['id', 'companyId', 'createdBy', 'createdAt', 'updatedAt', 'outstandingBalance'].includes(key)))
  const response = await fetch(apiUrl(path), { method: 'PUT', headers, body: JSON.stringify({ ...editable, ...changes }) })
  expect(response.status).toBe(200)
}

const getField = (label: RegExp) => screen.getByLabelText(label) as HTMLInputElement
const getButton = (name: string) => screen.getByRole('button', { name }) as HTMLButtonElement
const retypeText = async (label: RegExp, text: string) => {
  await userEvent.clear(getField(label))
  if (text) await userEvent.type(getField(label), text)
}
const discardDialog = () => screen.findByRole('dialog', { name: '¿Descartar los cambios?' })

describe.each(MODULES)('$resource: detail page', (month) => {
  const path = `/${month.resource}/${month.id}`

  it('shows the data and "Editar" leads to the edit form', async () => {
    const { router } = setup(path)
    expect(await screen.findByRole('heading', { level: 2, name: month.detailHeading })).toBeTruthy()
    expect(screen.getByRole('heading', { level: 1, name: month.title })).toBeTruthy()
    expect(screen.getAllByText(month.name).length).toBeGreaterThan(0)
    expect(screen.getAllByText(month.empty).length).toBeGreaterThan(0)
    await userEvent.click(screen.getByRole('link', { name: 'Editar' }))
    expect(await screen.findByRole('heading', { name: month.editTitle })).toBeTruthy()
    expect(router.state.location.pathname).toBe(`${path}/edit`)
  })

  it('without the edit permission there is no "Editar" and the edit route answers "Sin acceso"', async () => {
    const { router } = setup(path, { permissions: [`${month.permission}_READ`, `${month.permission}_CREATE`] })
    await screen.findByRole('heading', { level: 2, name: month.detailHeading })
    expect(screen.queryByRole('link', { name: 'Editar' })).toBeNull()
    await act(() => router.navigate(`${path}/edit`))
    expect(await screen.findByRole('heading', { name: 'Sin acceso' })).toBeTruthy()
  })

  it('404: does not exist; with a direct link it goes back to the unfiltered list', async () => {
    const { router } = setup(`/${month.resource}/otro-id`)
    expect(await screen.findByText(month.notFound)).toBeTruthy()
    await userEvent.click(screen.getByRole('link', { name: 'Volver al listado' }))
    expect(await screen.findByRole('table')).toBeTruthy()
    expect(router.state.location).toMatchObject({ pathname: `/${month.resource}`, search: '' })
  })

  it('load error: "Reintentar" queries again', async () => {
    setup(path)
    let failed = false
    server.use(http.get(apiUrl(`/companies/1/${month.resource}/:id`), () => {
      if (failed) return undefined
      failed = true
      return fail(503)
    }))
    expect(await screen.findByRole('alert')).toBeTruthy()
    await userEvent.click(getButton('Reintentar'))
    expect(await screen.findByRole('heading', { level: 2, name: month.detailHeading })).toBeTruthy()
  })

  it('"Volver al listado" keeps filters and page, also after going through the edit form', async () => {
    const { router } = setup(`/${month.resource}?status=ACTIVE&page=1`)
    const row = (await screen.findAllByRole('link', { name: 'Ver ficha' }))[0]
    await userEvent.click(row)
    await userEvent.click(await screen.findByRole('link', { name: 'Editar' }))
    await screen.findByRole('heading', { name: month.editTitle })
    await userEvent.click(getButton('Cancelar'))
    await userEvent.click(await screen.findByRole('link', { name: 'Volver al listado' }))
    expect(await screen.findByRole('table')).toBeTruthy()
    expect(router.state.location.search).toBe('?status=ACTIVE&page=1')
  })

  it("switching company goes to the new company's list", async () => {
    const { router, store } = setup(path)
    await screen.findByRole('heading', { level: 2, name: month.detailHeading })
    await userEvent.selectOptions(await screen.findByLabelText('Empresa'), '2')
    await waitFor(() => expect(router.state.location.pathname).toBe(`/${month.resource}`))
    expect(selectActiveCompanyId(store.getState())).toBe(2)
    expect(await screen.findByRole('table')).toBeTruthy()
  })

  it('"/new" is the creation form, not an id', async () => {
    setup(`/${month.resource}/new`)
    expect(await screen.findByRole('heading', { name: month.newTitle })).toBeTruthy()
    expect(getButton(month.newTitle.replace('Nuevo', 'Guardar'))).toBeTruthy()
  })

  it('without the flag: Página no encontrada', async () => {
    vi.stubEnv(`VITE_FEATURE_${month.permission}`, 'false')
    setup(path)
    expect(await screen.findByText('Página no encontrada')).toBeTruthy()
  })
})

describe.each(MODULES)('$resource: editing', (month) => {
  const path = `/${month.resource}/${month.id}`
  const apiPath = `/companies/1${path}`
  const openForm = async (options?: Parameters<typeof setup>[1]) => {
    const view = setup(`${path}/edit`, options)
    await screen.findByRole('heading', { name: month.editTitle })
    return view
  }

  it('preloads the data; without changes it cannot be saved, nor after undoing them', async () => {
    await openForm()
    expect(getField(month.nameField).value).toBe(month.name)
    expect(getField(month.taxIdField).value).toMatch(/^\d{3}-\d{5}-\d$/)
    expect(getButton('Guardar cambios').disabled).toBe(true)
    // Going through the document reformats it: it does not count as a change.
    await userEvent.click(getField(month.taxIdField))
    await userEvent.tab()
    expect(getButton('Guardar cambios').disabled).toBe(true)
    await userEvent.type(getField(month.nameField), 'X')
    expect(getButton('Guardar cambios').disabled).toBe(false)
    await userEvent.type(getField(month.nameField), '{Backspace}')
    expect(getButton('Guardar cambios').disabled).toBe(true)
  })

  it('200: sends the version, omits the emptied optional field and opens the detail page with "Cambios guardados"', async () => {
    const { router, puts } = await openForm()
    await retypeText(month.nameField, 'Nombre Nuevo')
    await retypeText(month.phoneField, '')
    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText('Cambios guardados')).toBeTruthy()
    expect(router.state.location.pathname).toBe(path)
    expect(screen.queryByRole('dialog')).toBeNull()
    expect(puts).toHaveLength(1)
    expect(puts[0]).toMatchObject({ [month.nameKey]: 'Nombre Nuevo', version: 0 })
    expect(puts[0]).not.toHaveProperty(month.phoneKey)
    expect(screen.getByText('Nombre Nuevo')).toBeTruthy()
    const phone = screen.getByText('Teléfono').parentElement as HTMLElement
    expect(within(phone).getByText(month.empty)).toBeTruthy()
    // The notice does not stay in the history: it does not reappear on reload.
    await waitFor(() => expect(router.state.location.state).toEqual({ from: `/${month.resource}` }))
    // The list is also refreshed.
    await userEvent.click(screen.getByRole('link', { name: 'Volver al listado' }))
    await userEvent.type(await screen.findByRole('searchbox'), 'Nombre Nuevo')
    expect(await screen.findByRole('cell', { name: 'Nombre Nuevo' })).toBeTruthy()
  })

  it('400: errors in their fields; 403: notice; 404: does not exist', async () => {
    await openForm()
    await retypeText(month.nameField, 'Otro')
    const respondWith = (response: () => Response) => server.use(http.put(apiUrl(apiPath), response))
    respondWith(() => fail(400, 'Error de validación', `${month.phoneKey}: Rechazado por el servidor`))
    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText('Rechazado por el servidor')).toBeTruthy()
    expect(getField(month.phoneField).getAttribute('aria-invalid')).toBe('true')
    respondWith(() => fail(403))
    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText('No tienes permiso para editar este registro.')).toBeTruthy()
    respondWith(() => fail(404))
    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText(month.notFound)).toBeTruthy()
  })

  it('409 by version: "Seguir editando" keeps what was typed and conflicts again; "Cargar la versión actual" fetches it', async () => {
    const { puts } = await openForm()
    await retypeText(month.nameField, 'Mi cambio')
    await editElsewhere(apiPath, { [month.nameKey]: 'Cambio ajeno' })
    const conflict = 'Otro usuario modificó este registro mientras lo editabas.'

    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText(conflict)).toBeTruthy()
    expect(getField(month.nameField).value).toBe('Mi cambio')
    await userEvent.click(getButton('Seguir editando'))
    expect(screen.queryByText(conflict)).toBeNull()
    expect(getField(month.nameField).value).toBe('Mi cambio')

    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText(conflict)).toBeTruthy()
    expect(puts.filter((body) => body[month.nameKey] === 'Mi cambio').map((body) => body.version)).toEqual([0, 0])

    await userEvent.click(getButton('Cargar la versión actual'))
    expect(getField(month.nameField).value).toBe('Cambio ajeno')
    expect(getButton('Guardar cambios').disabled).toBe(true)
    await retypeText(month.nameField, 'Definitivo')
    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText('Cambios guardados')).toBeTruthy()
    expect(puts.at(-1)).toMatchObject({ [month.nameKey]: 'Definitivo', version: 1 })
  })

  it('409 by document: error in the field, without a conflict notice', async () => {
    await openForm()
    // Document of the second sample record.
    const otherId = month.resource === 'customers' ? customerIdAt(1) : supplierIdAt(1)
    const response = await fetch(apiUrl(`/companies/1/${month.resource}/${otherId}`), { headers: { Authorization: 'Bearer t' } })
    const { data } = await response.json() as { data: { taxId: string } }
    await retypeText(month.taxIdField, data.taxId)
    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText('Ya existe un registro con este documento en la empresa.')).toBeTruthy()
    expect(getField(month.taxIdField).getAttribute('aria-invalid')).toBe('true')
    expect(screen.queryByText(/Otro usuario modificó/)).toBeNull()
  })

  it('409 and the query fails: generic notice', async () => {
    await openForm()
    await retypeText(month.nameField, 'Otro')
    server.use(http.put(apiUrl(apiPath), () => fail(409)), http.get(apiUrl(apiPath), () => fail(503)))
    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText('No pudimos guardar por un conflicto. Inténtalo de nuevo.')).toBeTruthy()
    expect(getField(month.nameField).value).toBe('Otro')
  })

  it('504: a single request and "Ver ficha"', async () => {
    await openForm()
    await retypeText(month.nameField, 'Otro')
    let calls = 0
    server.use(http.put(apiUrl(apiPath), () => { calls++; return fail(504) }))
    await userEvent.click(getButton('Guardar cambios'))
    expect(await screen.findByText('No pudimos confirmar si se guardó. Revisa la ficha antes de intentarlo otra vez.')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Ver ficha' }).getAttribute('href')).toBe(path)
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(calls).toBe(1)
    expect(getField(month.nameField).value).toBe('Otro')
  })

  it('double submit: a single request', async () => {
    const { puts } = await openForm({ latencyMs: 30 })
    await retypeText(month.nameField, 'Otro')
    const form = getButton('Guardar cambios').closest('form') as HTMLFormElement
    act(() => { form.requestSubmit(); form.requestSubmit() })
    expect(await screen.findByText('Cambios guardados')).toBeTruthy()
    expect(puts).toHaveLength(1)
  })

  it('a background refetch neither overwrites what was typed nor changes the version sent', async () => {
    const { store, puts } = await openForm()
    await retypeText(month.nameField, 'Escribiendo')
    await editElsewhere(apiPath, { [month.nameKey]: 'Cambio ajeno' })
    const key = { companyId: 1, id: month.id }
    const refetched = await act(async () => {
      const { data } = month.resource === 'customers'
        ? await store.dispatch(customersApi.endpoints.getCustomer.initiate(key, { forceRefetch: true, subscribe: false }))
        : await store.dispatch(suppliersApi.endpoints.getSupplier.initiate(key, { forceRefetch: true, subscribe: false }))
      return data?.version
    })
    expect(refetched).toBe(1)
    expect(getField(month.nameField).value).toBe('Escribiendo')
    await userEvent.click(getButton('Guardar cambios'))
    await screen.findByText(/Otro usuario modificó/)
    expect(puts.at(-1)).toMatchObject({ [month.nameKey]: 'Escribiendo', version: 0 })
  })

  it('"Cancelar": leaves without changes; asks for confirmation with changes', async () => {
    const { router } = await openForm()
    await retypeText(month.nameField, 'Otro')
    await userEvent.click(getButton('Cancelar'))
    await userEvent.click(within(await discardDialog()).getByRole('button', { name: 'Seguir editando' }))
    expect(router.state.location.pathname).toBe(`${path}/edit`)
    expect(getField(month.nameField).value).toBe('Otro')
    await userEvent.click(getButton('Cancelar'))
    await userEvent.click(within(await discardDialog()).getByRole('button', { name: 'Descartar' }))
    await waitFor(() => expect(router.state.location.pathname).toBe(path))
    await userEvent.click(await screen.findByRole('link', { name: 'Editar' }))
    await screen.findByRole('heading', { name: month.editTitle })
    await userEvent.click(getButton('Cancelar'))
    await waitFor(() => expect(router.state.location.pathname).toBe(path))
    expect(screen.queryByRole('dialog')).toBeNull()
  })

  it('the menu also asks for confirmation with unsaved changes', async () => {
    const { router } = await openForm()
    await retypeText(month.nameField, 'Otro')
    await userEvent.click(await screen.findByRole('link', { name: 'Empresa y equipo' }))
    expect(await discardDialog()).toBeTruthy()
    expect(router.state.location.pathname).toBe(`${path}/edit`)
  })

  it('switching company with changes: asks first; cancelling keeps the company and what was typed', async () => {
    const { router, store } = await openForm()
    await retypeText(month.nameField, 'Otro')
    const selector = await screen.findByLabelText('Empresa') as HTMLSelectElement
    await userEvent.selectOptions(selector, '2')
    await userEvent.click(within(await discardDialog()).getByRole('button', { name: 'Seguir editando' }))
    expect(selectActiveCompanyId(store.getState())).toBe(1)
    expect(selector.value).toBe('1')
    expect(getField(month.nameField).value).toBe('Otro')
    await userEvent.selectOptions(selector, '2')
    await userEvent.click(within(await discardDialog()).getByRole('button', { name: 'Descartar' }))
    await waitFor(() => expect(router.state.location.pathname).toBe(`/${month.resource}`))
    expect(selectActiveCompanyId(store.getState())).toBe(2)
  })
})

describe('customers: detail page tabs', () => {
  const path = `/customers/${customerIdAt(0)}`

  const FINANCE = [...ALL, 'RECEIVABLES_READ', 'SALES_READ', 'INVOICES_READ']
  beforeEach(() => {
    vi.stubEnv('VITE_FEATURE_RECEIVABLES', 'true')
    vi.stubEnv('VITE_FEATURE_SALES', 'true')
    vi.stubEnv('VITE_FEATURE_INVOICES', 'true')
    server.use(...createReceivablesHandlers({ latencyMs: 0 }))
  })

  it('Información: mockup order, no credit limit and with the balance from receivables', async () => {
    setup(path, { permissions: FINANCE })
    await screen.findByRole('heading', { level: 2, name: 'Sarai Rodríguez' })
    expect(screen.getByText('Persona física · Activo')).toBeTruthy()
    const labels = [...document.querySelectorAll('article small')].map((element) => element.textContent)
    expect(labels).toEqual(['Teléfono', 'Correo', 'Condición de pago', 'Balance pendiente', 'Cédula o RNC', 'Teléfono alternativo',
      'Dirección', 'Provincia', 'Municipio', 'País', 'Comprobante habitual', 'Categoría', 'Observaciones'])
    const balance = screen.getByText('Balance pendiente').parentElement as HTMLElement
    // 18,500.00 + 3,835.00 + 14,553.34 (21,830.00 minus a third); the paid one does not add up.
    expect(await within(balance).findByText('RD$ 36,888.34')).toBeTruthy()
    expect(screen.queryByText(/Límite de crédito|Crédito disponible/)).toBeNull()
  })

  it('real detail (same body as creation): no version or balance, and empty values omitted', async () => {
    setup(path)
    server.use(http.get(apiUrl(`/companies/1/customers/${customerIdAt(0)}`), () => ok({
      id: customerIdAt(0), companyId: 1, customerType: 'LEGAL_ENTITY', fullName: 'Comercial Duarte SRL', taxId: '130000002',
      country: 'DO', fiscalReceiptType: 'TAX_CREDIT', paymentTerm: 'CREDIT', category: 'REGULAR',
      status: 'ACTIVE', createdBy: 'u1', createdAt: '2026-12-14T14:00:00Z', updatedAt: '2026-12-14T14:00:00Z',
    })))
    expect(await screen.findByRole('heading', { level: 2, name: 'Comercial Duarte SRL' })).toBeTruthy()
    expect(screen.getByText('Persona jurídica · Activo')).toBeTruthy()
    expect(screen.getByText('Crédito fiscal')).toBeTruthy()
    const phone = screen.getByText('Teléfono').parentElement as HTMLElement
    expect(within(phone).getByText('Sin información')).toBeTruthy()
  })

  it('the tab goes in the URL and does not lose the list filters', async () => {
    const { router } = setup({ pathname: path, search: '?tab=payments', state: { from: '/customers?q=sarai' } })
    expect(await screen.findByText(NO_RECEIVABLES_ACCESS)).toBeTruthy()
    expect(getButton('Pagos').getAttribute('aria-pressed')).toBe('true')
    await userEvent.click(getButton('Facturas'))
    expect(router.state.location.search).toBe('?tab=invoices')
    expect(screen.getByText(NO_SALES_ACCESS)).toBeTruthy()
    await userEvent.click(getButton('Estado de cuenta'))
    expect(router.state.location.search).toBe('?tab=statement')
    expect(screen.getByText(NO_RECEIVABLES_ACCESS)).toBeTruthy()
    await userEvent.click(getButton('Información'))
    expect(router.state.location.search).toBe('')
    await userEvent.click(screen.getByRole('link', { name: 'Volver al listado' }))
    await waitFor(() => expect(router.state.location.search).toBe('?q=sarai'))
  })

  it('without RECEIVABLES_READ the balance is neither shown nor requested', async () => {
    let calls = 0
    server.use(http.get(apiUrl('/companies/1/receivables/customer-balances'), () => { calls++ }))
    setup(path)
    await screen.findByRole('heading', { level: 2, name: 'Sarai Rodríguez' })
    expect(screen.queryByText('Balance pendiente')).toBeNull()
    cleanup()
    setup('/customers?q=Sarai')
    await screen.findByRole('cell', { name: 'Sarai Rodríguez' })
    expect(screen.queryByRole('columnheader', { name: 'Balance pendiente' })).toBeNull()
    expect(calls).toBe(0)
  })

  it('list: each customer\'s balance, "RD$ 0.00" if nothing is owed', async () => {
    setup('/customers?q=Manuel', { permissions: FINANCE })
    const cellsOf = async (name: string) => within((await screen.findByRole('cell', { name })).closest('tr') as HTMLElement).getAllByRole('cell')
    // Balance pendiente is the fifth column.
    await waitFor(async () => expect((await cellsOf('Ángel Manuel Francis Santana'))[4].textContent).toBe('RD$ 1,475.00'))
    cleanup()
    setup('/customers?q=Carmen', { permissions: FINANCE })
    await waitFor(async () => expect((await cellsOf('Carmen Báez 13'))[4].textContent).toBe('RD$ 0.00'))
  })

  it('Estado de cuenta: credit invoices, paid ones too, with a link to their receivable', async () => {
    setup(`${path}?tab=statement`, { permissions: FINANCE })
    const table = await screen.findByRole('table', { name: 'Facturas a crédito' })
    expect((await within(table).findAllByRole('link')).map((element) => element.textContent)).toEqual(['FAC-900001', 'FAC-900004', 'FAC-900014', 'FAC-900008'])
    expect(within(table).getAllByRole('link')[0].getAttribute('href')).toMatch(/^\/receivables\//)
    expect(within(table).getByText(/^Pagad[ao]$/)).toBeTruthy()
  })

  it("Pagos: the customer's collections, most recent first, with a link to the invoice each one lowered", async () => {
    setup(`${path}?tab=payments`, { permissions: [...FINANCE, 'PAYMENTS_READ'] })
    const table = await screen.findByRole('table', { name: 'Cobros del cliente' })
    const links = await within(table).findAllByRole('link')
    // Paid 20 and 80 days ago.
    expect(links.map((element) => element.textContent)).toEqual(['FAC-900014', 'FAC-900008'])
    expect(links[0].getAttribute('href')).toMatch(/^\/receivables\//)
    const cells = within(links[0].closest('tr') as HTMLElement).getAllByRole('cell').map((cell) => cell.textContent)
    expect(cells[0]).toMatch(/^REC-\d{6}$/)
    expect(cells.slice(3, 4)).toEqual(['Transferencia'])
    expect(cells[5]).toBe('RD$ 12,980.00')
    cleanup()
    setup(`/customers/${customerIdAt(2)}?tab=payments`, { permissions: [...FINANCE, 'PAYMENTS_READ'] })
    expect(await screen.findByText('Este cliente aún no tiene cobros registrados.')).toBeTruthy()
    cleanup()
    setup(`${path}?tab=payments`, { permissions: FINANCE })
    expect(await screen.findByText(NO_PAYMENTS_ACCESS)).toBeTruthy()
  })

  it("Facturas: the customer's sales, with a link to the invoice", async () => {
    let customerId: string | null = null
    setup(`${path}?tab=invoices`, { permissions: FINANCE })
    server.use(http.get(apiUrl('/companies/1/sales'), ({ request }) => {
      customerId = new URL(request.url).searchParams.get('customerId')
      return ok({ items: [{
        invoiceId: 'f1', number: 'FAC-000001', ncf: 'B0200000001', receiptType: 'CONSUMIDOR_FINAL', customerId: customerIdAt(0), customerName: 'Sarai Rodríguez',
        issueDate: '2026-12-20', paymentCondition: 'CASH', total: '118.00', credited: '0.00', collected: '118.00', balance: '0.00', paymentStatus: 'PAID',
      }], page: 0, size: 10, totalElements: 1, totalPages: 1, summary: {} })
    }))
    expect((await screen.findByRole('link', { name: 'FAC-000001' })).getAttribute('href')).toBe('/invoices/f1')
    expect(customerId).toBe(customerIdAt(0))
  })
})

describe('customers: list', () => {
  it('without indicators, which the backend does not have yet', async () => {
    let summaryCalls = 0
    setup('/customers')
    server.use(http.get(apiUrl('/companies/1/customers/summary'), () => { summaryCalls++ }))
    const row = (await screen.findByRole('cell', { name: 'Ana Pérez 1' })).closest('tr') as HTMLElement
    expect(within(row).getByRole('link', { name: 'Ver ficha' })).toBeTruthy()
    expect(within(row).getByRole('link', { name: 'Editar' })).toBeTruthy()
    expect(screen.queryByText('Total de clientes')).toBeNull()
    expect(summaryCalls).toBe(0)
    expect(screen.getByPlaceholderText('Busca por nombre, documento o teléfono')).toBeTruthy()
  })

  it('filters go in the URL and are sent as q and status; without results, empty state', async () => {
    const requests: URL[] = []
    const { router } = setup('/customers')
    server.events.on('request:start', ({ request }) => {
      const url = new URL(request.url)
      if (url.pathname === '/companies/1/customers') requests.push(url)
    })
    await screen.findByRole('cell', { name: 'Ana Pérez 1' })
    await userEvent.selectOptions(screen.getByLabelText('Estado'), 'ACTIVE')
    await userEvent.type(screen.getByRole('searchbox'), 'zzz')
    expect(await screen.findByText('No hay resultados.')).toBeTruthy()
    expect(new URLSearchParams(router.state.location.search)).toEqual(new URLSearchParams('status=ACTIVE&q=zzz'))
    expect(Object.fromEntries(requests.at(-1)?.searchParams ?? [])).toMatchObject({ q: 'zzz', status: 'ACTIVE' })
    server.events.removeAllListeners()
  })

  it('the search is accent-sensitive, like customer-service', async () => {
    const { router } = setup('/customers?q=vasquez')
    expect(await screen.findByText('No hay resultados.')).toBeTruthy()
    await act(() => router.navigate('/customers?q=V%C3%A1squez'))
    expect(await screen.findByRole('cell', { name: 'Joan Manuel Vásquez' })).toBeTruthy()
  })

  it('with VITE_MOCK_CUSTOMERS (everything simulated) the indicators appear', async () => {
    vi.stubEnv('VITE_MOCK_CUSTOMERS', 'true')
    setup('/customers')
    expect(await screen.findByText('Total de clientes')).toBeTruthy()
  })
})

describe('suppliers: detail page', () => {
  const termTexts = () => [...document.querySelectorAll('article dt')].map((element) => element.textContent)
  const BEFORE_TERM = ['Contacto', 'Teléfono', 'Correo', 'Dirección', 'Categoría', 'Tipo de suministro', 'Condición de pago']

  it('grouped data and linked contact; the credit term appears only when it applies', async () => {
    const path = `/suppliers/${supplierIdAt(0)}`
    const { store } = setup(path)
    await screen.findByRole('heading', { level: 2, name: 'OfiCentro Dominicana' })
    expect(termTexts()).toEqual([...BEFORE_TERM, 'Balance pendiente'])
    expect(screen.getByText('Activo')).toBeTruthy()
    expect(screen.getByText(/900-00000-3/)).toBeTruthy()
    expect(screen.getByRole('link', { name: '(809) 555-0118' }).getAttribute('href')).toBe('tel:8095550118')
    await editElsewhere(`/companies/1${path}`, { paymentTerm: 'CREDIT', creditTermDays: 30 })
    act(() => { store.dispatch(suppliersApi.util.invalidateTags(['Supplier'])) })
    expect(await screen.findByText('30 días')).toBeTruthy()
    expect(termTexts()).toEqual([...BEFORE_TERM, 'Plazo de crédito', 'Balance pendiente'])
  })

  it('the disabled term does not count as a change when going back to Contado', async () => {
    setup(`/suppliers/${supplierIdAt(0)}/edit`)
    await screen.findByRole('heading', { name: 'Editar proveedor' })
    await userEvent.selectOptions(screen.getByLabelText(/Condición de pago/), 'CREDIT')
    await userEvent.selectOptions(screen.getByLabelText(/Plazo de crédito/), '30')
    expect(getButton('Guardar cambios').disabled).toBe(false)
    await userEvent.selectOptions(screen.getByLabelText(/Condición de pago/), 'CASH')
    expect(getButton('Guardar cambios').disabled).toBe(true)
  })
})
