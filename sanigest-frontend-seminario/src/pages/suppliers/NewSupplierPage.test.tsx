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

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'true'))
afterEach(() => { server.resetHandlers(); resetSuppliersMock(); vi.unstubAllEnvs() })
afterAll(() => server.close())

/** Active membership with its effective permissions: `SUPPLIERS_CREATE` decides the access. */
function membershipHandler(role: string, permissions: string[] = ['SUPPLIERS_CREATE']) {
  return http.get(apiUrl('/companies/:id/permissions/me'), () => ok({ companyId: 1, membershipId: 'm-1', role, permissions }))
}

/** Handlers of the mock (without latency) that also count the requests. */
function useMock(latencyMs = 0) {
  const state = { calls: 0 }
  server.use(
    membershipHandler('PURCHASING_MANAGER'),
    http.post(apiUrl('/companies/:id/suppliers'), () => { state.calls++ }),
    ...createSuppliersHandlers({ latencyMs }),
  )
  return state
}

function renderPage() {
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(
    [{ path: '/', element: <p>Inicio</p> }, { path: '/suppliers/new', element: <SuppliersRoute /> }],
    { initialEntries: ['/suppliers/new'] },
  )
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return router
}

const getField = (label: RegExp) => screen.getByLabelText(label) as HTMLInputElement | HTMLSelectElement
const saveSupplier = () => userEvent.click(screen.getByRole('button', { name: 'Guardar proveedor' }))
const findName = () => screen.findByLabelText(/^Nombre comercial o razón social/) as Promise<HTMLInputElement>

/** Name, document and category: what is always asked for. */
const fillRequired = async (text = 'Sol') => {
  await userEvent.type(await findName(), text)
  await userEvent.type(getField(/RNC o cédula/), '401007551')
  await userEvent.selectOptions(getField(/Categoría principal/), 'MAINTENANCE')
}

describe('NewSupplierPage', () => {
  it('shows the mockup without supplies or category management', async () => {
    useMock()
    renderPage()
    await findName()
    expect(screen.getByRole('heading', { level: 1, name: 'Proveedores' })).toBeTruthy()
    expect(screen.getByRole('heading', { name: 'Nuevo proveedor' })).toBeTruthy()
    expect(screen.getByText('Registra la información comercial de tu proveedor.')).toBeTruthy()
    expect(screen.queryByText(/Productos y servicios suministrados/)).toBeNull()
    expect(screen.queryByRole('button', { name: /Agregar/ })).toBeNull()
    expect(screen.queryByText(/Administrar categorías/)).toBeNull()
    expect(screen.queryByText(/artículos asociados|Selecciona artículos del catálogo/)).toBeNull()
    expect(getField(/Tipo de suministro/).value).toBe('BOTH')
    expect(getField(/Categoría principal/).value).toBe('')
    expect(getField(/Estado del proveedor/).value).toBe('ACTIVE')
    expect(getField(/Observaciones/).getAttribute('placeholder')).toBe('Condiciones comerciales, información adicional...')
  })

  it('the term is disabled and goes back to "No aplica" with Contado', async () => {
    useMock()
    renderPage()
    await findName()
    expect(getField(/Plazo de crédito/).disabled).toBe(true)
    await userEvent.selectOptions(getField(/Condición de pago/), 'CREDIT')
    expect(getField(/Plazo de crédito/).disabled).toBe(false)
    await fillRequired()
    await saveSupplier()
    expect(await screen.findByText('Selecciona el plazo de crédito')).toBeTruthy()
    await userEvent.selectOptions(getField(/Plazo de crédito/), '30')
    await userEvent.selectOptions(getField(/Condición de pago/), 'CASH')
    expect(getField(/Plazo de crédito/).disabled).toBe(true)
    expect(getField(/Plazo de crédito/).value).toBe('')
  })

  it('on credit it asks for a phone or email; the error clears on typing the email or switching to Contado', async () => {
    useMock()
    renderPage()
    await fillRequired()
    await userEvent.selectOptions(getField(/Condición de pago/), 'CREDIT')
    await userEvent.selectOptions(getField(/Plazo de crédito/), '30')
    await saveSupplier()
    expect(await screen.findByText('Con crédito, indica un teléfono o un correo')).toBeTruthy()
    await userEvent.type(getField(/Correo electrónico/), 'ventas@sol.do')
    await waitFor(() => expect(screen.queryByText('Con crédito, indica un teléfono o un correo')).toBeNull())
    await userEvent.clear(getField(/Correo electrónico/))
    await saveSupplier()
    expect(await screen.findByText('Con crédito, indica un teléfono o un correo')).toBeTruthy()
    await userEvent.selectOptions(getField(/Condición de pago/), 'CASH')
    await waitFor(() => expect(screen.queryByText('Con crédito, indica un teléfono o un correo')).toBeNull())
  })

  it('without name, document or category it is not sent', async () => {
    const state = useMock()
    renderPage()
    await findName()
    await saveSupplier()
    expect(await screen.findAllByText('Es obligatorio')).toHaveLength(3)
    expect(state.calls).toBe(0)
  })

  it('formats the document on leaving the field', async () => {
    useMock()
    renderPage()
    await findName()
    await userEvent.type(getField(/RNC o cédula/), '401007551')
    await userEvent.tab()
    expect(getField(/RNC o cédula/).value).toBe('401-00755-1')
  })

  it('201: summary and "Registrar otro proveedor" with the form empty', async () => {
    useMock()
    renderPage()
    await userEvent.type(await findName(), 'Distribuidora Sol')
    await userEvent.type(getField(/RNC o cédula/), '401-00755-1')
    await userEvent.type(getField(/Correo electrónico/), 'Compras@Sol.do')
    await userEvent.selectOptions(getField(/Categoría principal/), 'MAINTENANCE')
    await userEvent.selectOptions(getField(/Condición de pago/), 'BOTH')
    await userEvent.selectOptions(getField(/Plazo de crédito/), '60')
    await saveSupplier()
    expect(await screen.findByText('Proveedor registrado correctamente')).toBeTruthy()
    expect(screen.getByText('Distribuidora Sol')).toBeTruthy()
    expect(screen.getByText('401-00755-1')).toBeTruthy()
    expect(screen.getByText('compras@sol.do')).toBeTruthy()
    expect(screen.getByText('Productos y servicios')).toBeTruthy()
    expect(screen.getByText('Mantenimiento')).toBeTruthy()
    expect(screen.getByText('Ambas')).toBeTruthy()
    expect(screen.getByText('60 días')).toBeTruthy()
    expect(screen.getByText('Activo')).toBeTruthy()
    expect(screen.getAllByText('Sin datos')).toHaveLength(2)
    await userEvent.click(screen.getByRole('button', { name: 'Registrar otro proveedor' }))
    expect((await findName()).value).toBe('')
  })

  it('400: server errors per field', async () => {
    useMock()
    server.use(http.post(apiUrl('/companies/1/suppliers'), () =>
      fail(400, 'Error de validación', 'phone: Rechazado por el servidor; body: Propiedad no permitida')))
    renderPage()
    await fillRequired()
    await saveSupplier()
    expect(await screen.findByText('Rechazado por el servidor')).toBeTruthy()
    expect(getField(/^Teléfono/).getAttribute('aria-invalid')).toBe('true')
    expect(screen.getByText(/esta pantalla no coincide/)).toBeTruthy()
  })

  it('409: duplicate document shown in the field', async () => {
    useMock()
    renderPage()
    await fillRequired()
    await saveSupplier()
    await userEvent.click(await screen.findByRole('button', { name: 'Registrar otro proveedor' }))
    await fillRequired('Otro')
    await saveSupplier()
    expect(await screen.findByText('Ya existe un proveedor con este documento en la empresa.')).toBeTruthy()
    expect(getField(/RNC o cédula/).getAttribute('aria-invalid')).toBe('true')
  })

  it('403, 404 (without backend) and 504 without retry', async () => {
    const state = useMock()
    renderPage()
    await fillRequired()
    server.use(http.post(apiUrl('/companies/1/suppliers'), () => fail(403, 'Prohibido')))
    await saveSupplier()
    expect(await screen.findByText('No tienes permiso para registrar proveedores en esta empresa.')).toBeTruthy()
    server.use(http.post(apiUrl('/companies/1/suppliers'), () => fail(404, 'No encontrado')))
    await saveSupplier()
    expect(await screen.findByText('El registro de proveedores no está disponible en este momento.')).toBeTruthy()
    let timeouts = 0
    server.use(http.post(apiUrl('/companies/1/suppliers'), () => { timeouts++; return fail(504, 'Tiempo agotado') }))
    await saveSupplier()
    expect(await screen.findByText(/No pudimos confirmar si el proveedor se registró\./)).toBeTruthy()
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(timeouts).toBe(1)
    expect(state.calls).toBe(0)
  })

  it('double submit: a single request', async () => {
    const state = useMock(50)
    renderPage()
    await fillRequired()
    const form = screen.getByRole('button', { name: 'Guardar proveedor' }).closest('form') as HTMLFormElement
    form.requestSubmit()
    form.requestSubmit()
    expect(await screen.findByText('Proveedor registrado correctamente')).toBeTruthy()
    expect(state.calls).toBe(1)
  })

  it('Cancelar with changes asks for confirmation; without changes, leaves', async () => {
    useMock()
    const router = renderPage()
    await fillRequired()
    await userEvent.click(screen.getByRole('button', { name: 'Cancelar' }))
    const dialog = screen.getByRole('dialog', { name: '¿Descartar los cambios?' })
    await userEvent.click(within(dialog).getByRole('button', { name: 'Seguir editando' }))
    expect(router.state.location.pathname).toBe('/suppliers/new')
    await userEvent.click(screen.getByRole('button', { name: 'Cancelar' }))
    await userEvent.click(within(screen.getByRole('dialog', { name: '¿Descartar los cambios?' })).getByRole('button', { name: 'Descartar' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
  })
})

describe('SuppliersRoute', () => {
  it('without the flag: Página no encontrada', async () => {
    vi.stubEnv('VITE_FEATURE_SUPPLIERS', 'false')
    server.use(membershipHandler('OWNER'))
    renderPage()
    expect(await screen.findByText('Página no encontrada')).toBeTruthy()
  })

  it('without SUPPLIERS_CREATE it shows "Sin acceso"', async () => {
    server.use(membershipHandler('CASHIER', ['CUSTOMERS_READ']))
    renderPage()
    expect(await screen.findByRole('heading', { name: 'Sin acceso' })).toBeTruthy()
  })
})
