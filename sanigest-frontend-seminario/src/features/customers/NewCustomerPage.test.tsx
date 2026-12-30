// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { apiUrl, fail, ok, server } from '@/test/server'
import { NewCustomerPage } from './NewCustomerPage'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

const customer = {
  id: 'c1', companyId: 1, customerType: 'INDIVIDUAL', fullName: 'Ana Pérez', taxId: '00113918205', primaryPhone: null,
  email: 'ana@example.com', secondaryPhone: null, address: null, province: null, municipality: null,
  country: 'República Dominicana', fiscalReceiptType: 'TAX_CREDIT', paymentTerm: 'CASH', category: 'REGULAR',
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

const field = (label: RegExp) => screen.getByLabelText(label) as HTMLInputElement | HTMLSelectElement
const save = () => userEvent.click(screen.getByRole('button', { name: 'Guardar cliente' }))

describe('NewCustomerPage', () => {
  it('the labels change with the customer type', async () => {
    renderPage()
    expect(field(/^Nombre completo/)).toBeTruthy()
    expect(field(/^Cédula o RNC/)).toBeTruthy()
    await userEvent.selectOptions(field(/Tipo de cliente/), 'LEGAL_ENTITY')
    expect(field(/^Razón social/)).toBeTruthy()
    expect(field(/^RNC/)).toBeTruthy()
    expect(screen.queryByLabelText(/Nombre comercial|Límite de crédito|Plazo de pago/)).toBeNull()
    expect(field(/Teléfono alternativo/)).toBeTruthy()
    expect(field(/País/).value).toBe('República Dominicana')
  })

  it('the municipality comes from the province; in another country they are typed in', async () => {
    renderPage()
    const municipalities = () => [...(field(/^Municipio/) as HTMLSelectElement).options].map((o) => o.text)
    expect(municipalities()).toEqual(['Elige antes la provincia'])
    await userEvent.selectOptions(field(/^Provincia/), 'Peravia')
    expect(municipalities()).toEqual(['Selecciona un municipio', 'Baní', 'Matanzas', 'Nizao'])
    await userEvent.selectOptions(field(/^Municipio/), 'Baní')
    await userEvent.selectOptions(field(/^Provincia/), 'Santiago')
    expect(field(/^Municipio/).value).toBe('')

    await userEvent.selectOptions(field(/País/), 'Estados Unidos')
    expect(field(/^Provincia o estado/).value).toBe('')
    await userEvent.type(field(/^Provincia o estado/), 'Florida')
    await userEvent.type(field(/^Ciudad/), 'Miami')
    await userEvent.selectOptions(field(/País/), 'República Dominicana')
    expect([field(/^Provincia/).value, field(/^Municipio/).value]).toEqual(['', ''])
  })

  it('the receipt requires the document and revalidates', async () => {
    renderPage()
    await userEvent.type(field(/^Cédula o RNC/), '401007551')
    await userEvent.selectOptions(field(/Tipo de cliente/), 'LEGAL_ENTITY')
    await userEvent.clear(field(/^RNC/))
    await userEvent.type(field(/^RNC/), '00113918205')
    await userEvent.type(field(/^Razón social/), 'Sol SRL')
    await save()
    expect(await screen.findByText('Debe ser un RNC válido (9 dígitos)')).toBeTruthy()
    await userEvent.clear(field(/^RNC/))
    await userEvent.selectOptions(field(/Comprobante habitual/), 'TAX_CREDIT')
    expect(await screen.findByText('Es obligatorio para el comprobante B01')).toBeTruthy()
    expect(screen.getByText('El comprobante B01 requiere el RNC o la cédula del cliente.')).toBeTruthy()
    await userEvent.selectOptions(field(/Comprobante habitual/), 'FINAL_CONSUMER')
    await waitFor(() => expect(screen.queryByText('Es obligatorio para el comprobante B01')).toBeNull())
  })

  it('formats the document on leaving the field', async () => {
    renderPage()
    await userEvent.type(field(/^Cédula o RNC/), '00113918205')
    await userEvent.tab()
    expect(field(/^Cédula o RNC/).value).toBe('001-1391820-5')
  })

  it('201: summary and "Registrar otro cliente" with the form empty', async () => {
    const state = mockCreate(() => ok(customer, 201))
    renderPage()
    await userEvent.type(field(/^Nombre completo/), 'Ana Pérez')
    await userEvent.type(field(/^Cédula o RNC/), '001-1391820-5')
    await userEvent.type(field(/Correo electrónico/), 'Ana@Example.com')
    await userEvent.selectOptions(field(/Comprobante habitual/), 'TAX_CREDIT')
    await save()
    expect(await screen.findByText('Cliente registrado correctamente')).toBeTruthy()
    expect(state.bodies[0]).toEqual({
      customerType: 'INDIVIDUAL', fullName: 'Ana Pérez', taxId: '00113918205', email: 'ana@example.com',
      country: 'República Dominicana', fiscalReceiptType: 'TAX_CREDIT', paymentTerm: 'CASH', category: 'REGULAR', status: 'ACTIVE',
    })
    expect(screen.getByText('001-1391820-5')).toBeTruthy()
    expect(screen.getByText('Crédito fiscal')).toBeTruthy()
    expect(screen.getAllByText('Sin datos')).toHaveLength(1)
    await userEvent.click(screen.getByRole('button', { name: 'Registrar otro cliente' }))
    expect(field(/^Nombre completo/).value).toBe('')
  })

  it('400: errors per field', async () => {
    mockCreate(() => fail(400, 'Error de validación', 'fullName: Es obligatorio en el servidor; body: Propiedad no permitida'))
    renderPage()
    await userEvent.type(field(/^Nombre completo/), 'Ana')
    await save()
    expect(await screen.findByText('Es obligatorio en el servidor')).toBeTruthy()
    expect(screen.getByText(/esta pantalla no coincide/)).toBeTruthy()
  })

  it('409: duplicate document shown in the field', async () => {
    mockCreate(() => fail(409, 'Conflicto'))
    renderPage()
    await userEvent.type(field(/^Nombre completo/), 'Ana')
    await userEvent.type(field(/^Cédula o RNC/), '00113918205')
    await save()
    expect(await screen.findByText('Ya existe un cliente con este documento en la empresa.')).toBeTruthy()
    expect(field(/^Cédula o RNC/).getAttribute('aria-invalid')).toBe('true')
  })

  it('504: warns and does not retry', async () => {
    const state = mockCreate(() => fail(504, 'Tiempo agotado'))
    renderPage()
    await userEvent.type(field(/^Nombre completo/), 'Ana')
    await save()
    expect(await screen.findByText(/No pudimos confirmar si el cliente se registró\./)).toBeTruthy()
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(state.calls).toBe(1)
  })

  it('double submit: a single request', async () => {
    let release: () => void = () => {}
    const state = mockCreate(() => new Promise<Response>((resolve) => { release = () => resolve(ok(customer, 201)) }))
    renderPage()
    await userEvent.type(field(/^Nombre completo/), 'Ana')
    const form = screen.getByRole('button', { name: 'Guardar cliente' }).closest('form') as HTMLFormElement
    form.requestSubmit()
    form.requestSubmit()
    await waitFor(() => expect(state.calls).toBe(1))
    release()
    expect(await screen.findByText('Cliente registrado correctamente')).toBeTruthy()
    expect(state.calls).toBe(1)
  })

  it('Cancelar with changes asks for confirmation; without changes, leaves', async () => {
    const router = renderPage()
    await userEvent.type(field(/^Nombre completo/), 'Ana')
    await userEvent.click(screen.getByRole('button', { name: 'Cancelar' }))
    const dialog = screen.getByRole('dialog', { name: '¿Descartar los cambios?' })
    await userEvent.click(within(dialog).getByRole('button', { name: 'Seguir editando' }))
    expect(router.state.location.pathname).toBe('/customers/new')
    await userEvent.click(screen.getByRole('button', { name: 'Cancelar' }))
    await userEvent.click(within(screen.getByRole('dialog', { name: '¿Descartar los cambios?' })).getByRole('button', { name: 'Descartar' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
  })
})
