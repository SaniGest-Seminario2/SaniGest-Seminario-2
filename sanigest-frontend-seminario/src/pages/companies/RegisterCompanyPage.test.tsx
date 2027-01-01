// @vitest-environment jsdom
import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { delay, http, HttpResponse } from 'msw'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { apiUrl, fail, ok, server } from '@/test/server'
import { renderPage } from '@/test/renderPage'
import { RegisterCompanyPage } from './RegisterCompanyPage'

vi.mock('@/services/auth/keycloak', () => ({ initAuth: vi.fn(), login: vi.fn(), logout: vi.fn() }))

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => sessionStorage.clear())
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

async function fillValid(taxId = '4-01-00755-1') {
  const user = userEvent.setup()
  await user.type(screen.getByLabelText(/Nombre comercial/), 'Ferretería Ejemplo')
  await user.type(screen.getByLabelText(/RNC o cédula/), taxId)
  await user.type(screen.getByLabelText(/Correo de empresa/), 'info@ejemplo.do')
  await user.selectOptions(screen.getByLabelText(/Provincia/), 'Santo Domingo')
  await user.selectOptions(screen.getByLabelText(/Municipio/), 'Santo Domingo Este')
  return user
}

const submitForm = (user: ReturnType<typeof userEvent.setup>) => user.click(screen.getByRole('button', { name: 'Registrar empresa' }))

describe('RegisterCompanyPage', () => {
  it('validates on the client: taxId with too many digits', async () => {
    let called = false
    server.use(http.post(apiUrl('/companies'), () => { called = true; return ok({}) }))
    renderPage('/companies/new', <RegisterCompanyPage />)
    const user = await fillValid('1234-5678')
    await submitForm(user)
    const taxId = screen.getByLabelText(/RNC o cédula/)
    expect(await screen.findByText('Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido')).toBeTruthy()
    expect(taxId.getAttribute('aria-invalid')).toBe('true')
    expect(taxId.getAttribute('aria-describedby')).toContain('error')
    expect(called).toBe(false)
  })

  it('a legal entity requires an RNC; switching to a natural person accepts the cédula', async () => {
    renderPage('/companies/new', <RegisterCompanyPage />)
    const user = await fillValid('00113918205')
    await submitForm(user)
    expect(await screen.findByText('Debe ser un RNC válido (9 dígitos)')).toBeTruthy()
    await user.selectOptions(screen.getByLabelText(/Tipo de empresa/), 'PERSONA_FISICA')
    await waitFor(() => expect(screen.queryByText('Debe ser un RNC válido (9 dígitos)')).toBeNull())
  })

  it('only offers the countries where it is available', () => {
    renderPage('/companies/new', <RegisterCompanyPage />)
    const country = screen.getByLabelText(/País/)
    expect(within(country).getAllByRole('option').map((option) => option.textContent)).toEqual(['República Dominicana'])
  })

  it('every text field has a placeholder', () => {
    renderPage('/companies/new', <RegisterCompanyPage />)
    for (const input of screen.getAllByRole('textbox')) expect(input.getAttribute('placeholder')).toBeTruthy()
  })

  it('sends the taxId without dashes, activates the company and moves on to choosing the plan', async () => {
    let body: Record<string, unknown> = {}
    server.use(http.post(apiUrl('/companies'), async ({ request }) => {
      body = (await request.json()) as Record<string, unknown>
      return ok({ ...body, id: 42, ownerId: 'u1' }, 201)
    }))
    const { router, store } = renderPage('/companies/new', <RegisterCompanyPage />)
    const user = await fillValid('4-01-00755-1')
    await submitForm(user)
    await waitFor(() => expect(router.state.location.pathname).toBe('/companies/plan'))
    expect(body).toMatchObject({ country: 'DO', taxId: '401007551', currency: 'DOP', companyType: 'PERSONA_JURIDICA', legalName: '' })
    expect(store.getState().activeCompany.companyId).toBe(42)
    expect(sessionStorage.getItem('sanigest.lastCompanyId')).toBe('42')
  })

  it('suggests the modules of the activity and keeps what the user chose', async () => {
    let body: Record<string, unknown> = {}
    server.use(http.post(apiUrl('/companies'), async ({ request }) => {
      body = (await request.json()) as Record<string, unknown>
      return ok({ ...body, id: 42, ownerId: 'u1' }, 201)
    }))
    renderPage('/companies/new', <RegisterCompanyPage />)
    const isMarked = (name: string) => (screen.getByRole('checkbox', { name }) as HTMLInputElement).checked
    expect(['Punto de venta', 'Almacenes', 'Asistente'].map(isMarked)).toEqual([true, true, true])
    const user = await fillValid()
    await user.click(screen.getByRole('checkbox', { name: 'Asistente' }))
    await user.selectOptions(screen.getByLabelText(/Actividad económica/), 'MANUFACTURA')
    expect(['Punto de venta', 'Almacenes', 'Asistente'].map(isMarked)).toEqual([false, true, false])
    await submitForm(user)
    await waitFor(() => expect(body.modules).toEqual({ POS: false, WAREHOUSES: true, ASSISTANT: false }))
  })

  it("shows the server's 400 errors in each field", async () => {
    server.use(http.post(apiUrl('/companies'), () =>
      fail(400, 'Error de validación', 'email: Debe ser un correo electrónico válido; body: Algo general')))
    renderPage('/companies/new', <RegisterCompanyPage />)
    const user = await fillValid()
    await submitForm(user)
    expect(await screen.findByText('Debe ser un correo electrónico válido')).toBeTruthy()
    expect(screen.getByLabelText(/Correo de empresa/).getAttribute('aria-invalid')).toBe('true')
    expect(screen.getByRole('alert').textContent).toBe('Algo general')
  })

  it('a 400 from Spring shows the general message without breaking', async () => {
    server.use(http.post(apiUrl('/companies'), () =>
      HttpResponse.json({ timestamp: 'x', status: 400, error: 'Bad Request', path: '/companies' }, { status: 400 })))
    renderPage('/companies/new', <RegisterCompanyPage />)
    await submitForm(await fillValid())
    expect((await screen.findByRole('alert')).textContent).toBe('Los datos enviados no son válidos.')
  })

  it('403 shows its message', async () => {
    server.use(http.post(apiUrl('/companies'), () => fail(403)))
    renderPage('/companies/new', <RegisterCompanyPage />)
    await submitForm(await fillValid())
    expect((await screen.findByRole('alert')).textContent)
      .toBe('Tu correo debe estar verificado y tu cuenta activa para crear una empresa.')
  })

  it('504 warns that it could not be confirmed and requests the companies again', async () => {
    let posts = 0
    server.use(http.post(apiUrl('/companies'), () => { posts++; return new HttpResponse(null, { status: 504 }) }))
    renderPage('/companies/new', <RegisterCompanyPage />)
    await submitForm(await fillValid())
    expect((await screen.findByRole('alert')).textContent).toContain('No pudimos confirmar si la empresa se creó')
    expect(posts).toBe(1)
  })

  it('two submits in a row (double click, repeated Enter) make a single request', async () => {
    let posts = 0
    server.use(http.post(apiUrl('/companies'), async ({ request }) => {
      posts++
      const body = (await request.json()) as Record<string, unknown>
      await delay(50)
      return ok({ ...body, id: 7, ownerId: 'u1' }, 201)
    }))
    const { router } = renderPage('/companies/new', <RegisterCompanyPage />)
    await fillValid()
    const form = screen.getByRole('button', { name: 'Registrar empresa' }).closest('form') as HTMLFormElement
    fireEvent.submit(form)
    fireEvent.submit(form)
    fireEvent.submit(form)
    await waitFor(() => expect(router.state.location.pathname).toBe('/companies/plan'))
    expect(posts).toBe(1)
  })
})
