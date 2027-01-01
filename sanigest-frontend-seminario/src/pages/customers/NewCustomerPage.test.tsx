// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { apiUrl, fail, ok, server } from '@/test/server'
import { NewCustomerPage } from './NewCustomerPage'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

const customer = {
  id: 'c1', companyId: 1, customerType: 'INDIVIDUAL', fullName: 'Ana Pérez', taxId: '00113918205', primaryPhone: null,
  email: 'ana@example.com', secondaryPhone: null, address: null, province: null, municipality: null,
  country: 'DO', fiscalReceiptType: 'TAX_CREDIT', paymentTerm: 'CASH', category: 'REGULAR',
  status: 'ACTIVE', notes: null, createdBy: 'u1', createdAt: null, updatedAt: null,
}

function mockCreate(respond: () => Response | Promise<Response>) {
  const state = { calls: 0, bodies: [] as unknown[] }
  server.use(http.post(apiUrl('/companies/1/customers'), async ({ request }) => {
    state.calls++
    state.bodies.push(await request.json())
    return respond()
  }))
  return state
}

function renderPage() {
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(
    [{ path: '/', element: <p>Inicio</p> }, { path: '/customers/new', element: <NewCustomerPage /> }],
    { initialEntries: ['/customers/new'] },
  )
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return router
}

const getField = (label: RegExp) => screen.getByLabelText(label) as HTMLInputElement | HTMLSelectElement
const saveCustomer = () => userEvent.click(screen.getByRole('button', { name: 'Guardar cliente' }))

describe('NewCustomerPage', () => {
  it('the labels change with the customer type', async () => {
    renderPage()
    expect(getField(/^Nombre completo/)).toBeTruthy()
    expect(getField(/^Cédula o RNC/)).toBeTruthy()
    await userEvent.selectOptions(getField(/Tipo de cliente/), 'LEGAL_ENTITY')
    expect(getField(/^Razón social/)).toBeTruthy()
    expect(getField(/^RNC/)).toBeTruthy()
    expect(screen.queryByLabelText(/Nombre comercial|Límite de crédito|Plazo de pago/)).toBeNull()
    expect(getField(/Teléfono alternativo/)).toBeTruthy()
    expect(getField(/País/).value).toBe('DO')
  })

  it('the municipality comes from the province; in another country they are typed in', async () => {
    renderPage()
    const municipalityNames = () => [...(getField(/^Municipio/) as HTMLSelectElement).options].map((option) => option.text)
    expect(municipalityNames()).toEqual(['Elige antes la provincia'])
    await userEvent.selectOptions(getField(/^Provincia/), 'Peravia')
    expect(municipalityNames()).toEqual(['Selecciona un municipio', 'Baní', 'Matanzas', 'Nizao'])
    await userEvent.selectOptions(getField(/^Municipio/), 'Baní')
    await userEvent.selectOptions(getField(/^Provincia/), 'Santiago')
    expect(getField(/^Municipio/).value).toBe('')

    await userEvent.selectOptions(getField(/País/), 'Estados Unidos')
    expect(getField(/^Provincia o estado/).value).toBe('')
    await userEvent.type(getField(/^Provincia o estado/), 'Florida')
    await userEvent.type(getField(/^Ciudad/), 'Miami')
    await userEvent.selectOptions(getField(/País/), 'República Dominicana')
    expect([getField(/^Provincia/).value, getField(/^Municipio/).value]).toEqual(['', ''])
  })

  it('the receipt requires the document and revalidates', async () => {
    renderPage()
    await userEvent.type(getField(/^Cédula o RNC/), '401007551')
    await userEvent.selectOptions(getField(/Tipo de cliente/), 'LEGAL_ENTITY')
    await userEvent.clear(getField(/^RNC/))
    await userEvent.type(getField(/^RNC/), '00113918205')
    await userEvent.type(getField(/^Razón social/), 'Sol SRL')
    await saveCustomer()
    expect(await screen.findByText('Debe ser un RNC válido (9 dígitos)')).toBeTruthy()
    await userEvent.clear(getField(/^RNC/))
    await userEvent.selectOptions(getField(/Comprobante habitual/), 'TAX_CREDIT')
    expect(await screen.findByText('Es obligatorio para el comprobante B01')).toBeTruthy()
    expect(screen.getByText('El comprobante B01 requiere el RNC o la cédula del cliente.')).toBeTruthy()
    await userEvent.selectOptions(getField(/Comprobante habitual/), 'FINAL_CONSUMER')
    await waitFor(() => expect(screen.queryByText('Es obligatorio para el comprobante B01')).toBeNull())
  })

  it('formats the document on leaving the field', async () => {
    renderPage()
    await userEvent.type(getField(/^Cédula o RNC/), '00113918205')
    await userEvent.tab()
    expect(getField(/^Cédula o RNC/).value).toBe('001-1391820-5')
  })

  it('201: summary and "Registrar otro cliente" with the form empty', async () => {
    const state = mockCreate(() => ok(customer, 201))
    renderPage()
    await userEvent.type(getField(/^Nombre completo/), 'Ana Pérez')
    await userEvent.type(getField(/^Cédula o RNC/), '001-1391820-5')
    await userEvent.type(getField(/Correo electrónico/), 'Ana@Example.com')
    await userEvent.selectOptions(getField(/Comprobante habitual/), 'TAX_CREDIT')
    await saveCustomer()
    expect(await screen.findByText('Cliente registrado correctamente')).toBeTruthy()
    expect(state.bodies[0]).toEqual({
      customerType: 'INDIVIDUAL', fullName: 'Ana Pérez', taxId: '00113918205', email: 'ana@example.com',
      country: 'DO', fiscalReceiptType: 'TAX_CREDIT', paymentTerm: 'CASH', category: 'REGULAR', status: 'ACTIVE',
    })
    expect(screen.getByText('001-1391820-5')).toBeTruthy()
    expect(screen.getByText('Crédito fiscal')).toBeTruthy()
    expect(screen.getAllByText('Sin datos')).toHaveLength(1)
    await userEvent.click(screen.getByRole('button', { name: 'Registrar otro cliente' }))
    expect(getField(/^Nombre completo/).value).toBe('')
  })

  it('400: errors per field', async () => {
    mockCreate(() => fail(400, 'Error de validación', 'fullName: Es obligatorio en el servidor; body: Propiedad no permitida'))
    renderPage()
    await userEvent.type(getField(/^Nombre completo/), 'Ana')
    await saveCustomer()
    expect(await screen.findByText('Es obligatorio en el servidor')).toBeTruthy()
    expect(screen.getByText(/esta pantalla no coincide/)).toBeTruthy()
  })

  it('409: duplicate document shown in the field', async () => {
    mockCreate(() => fail(409, 'Conflicto'))
    renderPage()
    await userEvent.type(getField(/^Nombre completo/), 'Ana')
    await userEvent.type(getField(/^Cédula o RNC/), '00113918205')
    await saveCustomer()
    expect(await screen.findByText('Ya existe un cliente con este documento en la empresa.')).toBeTruthy()
    expect(getField(/^Cédula o RNC/).getAttribute('aria-invalid')).toBe('true')
  })

  it('504: warns and does not retry', async () => {
    const state = mockCreate(() => fail(504, 'Tiempo agotado'))
    renderPage()
    await userEvent.type(getField(/^Nombre completo/), 'Ana')
    await saveCustomer()
    expect(await screen.findByText(/No pudimos confirmar si el cliente se registró\./)).toBeTruthy()
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(state.calls).toBe(1)
  })

  it('double submit: a single request', async () => {
    let releaseResponse: () => void = () => {}
    const state = mockCreate(() => new Promise<Response>((resolve) => { releaseResponse = () => resolve(ok(customer, 201)) }))
    renderPage()
    await userEvent.type(getField(/^Nombre completo/), 'Ana')
    const form = screen.getByRole('button', { name: 'Guardar cliente' }).closest('form') as HTMLFormElement
    form.requestSubmit()
    form.requestSubmit()
    await waitFor(() => expect(state.calls).toBe(1))
    releaseResponse()
    expect(await screen.findByText('Cliente registrado correctamente')).toBeTruthy()
    expect(state.calls).toBe(1)
  })

  it('Cancelar with changes asks for confirmation; without changes, leaves', async () => {
    const router = renderPage()
    await userEvent.type(getField(/^Nombre completo/), 'Ana')
    await userEvent.click(screen.getByRole('button', { name: 'Cancelar' }))
    const dialog = screen.getByRole('dialog', { name: '¿Descartar los cambios?' })
    await userEvent.click(within(dialog).getByRole('button', { name: 'Seguir editando' }))
    expect(router.state.location.pathname).toBe('/customers/new')
    await userEvent.click(screen.getByRole('button', { name: 'Cancelar' }))
    await userEvent.click(within(screen.getByRole('dialog', { name: '¿Descartar los cambios?' })).getByRole('button', { name: 'Descartar' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
  })
})
