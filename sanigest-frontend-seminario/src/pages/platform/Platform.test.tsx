// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { initAuth, loginWithCode } from '@/services/auth/keycloak'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { apiUrl, fail, ok, server } from '@/test/server'
import { platformAccessOf } from '@/services/auth/platformAccess'
import type { PlatformCompany } from '@/types/platform'

vi.mock('@/services/auth/keycloak', () => ({
  initAuth: vi.fn(), login: vi.fn(), logout: vi.fn(), signIn: vi.fn(), loginWithCode: vi.fn(async () => {}),
}))

const createToken = (claims: object) => `h.${btoa(JSON.stringify(claims)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')}.s`
const ROLE = { realm_access: { roles: ['USER', 'PLATFORM_ADMIN'] } }
const GRANTED = createToken({ ...ROLE, amr: ['pwd', 'otp'] })
const WITHOUT_CODE = createToken({ ...ROLE, amr: ['pwd'] })
const REGULAR = createToken({ realm_access: { roles: ['USER'] }, amr: ['otp'] })

const COMPANY: PlatformCompany = {
  companyId: 2, name: 'Comercial Demo', taxId: '401007551', plan: 'BASIC', status: 'PAST_DUE', periodEnd: '2026-12-20T15:00:00Z',
  blockedAt: '2026-12-25T15:00:00Z', autoRenew: true, failedRenewals: 2, users: { used: 3, max: 3 }, invoices: { used: 1250, max: 2000 },
  assistantQuestions: { used: 4, max: 30 }, lastActivity: '2026-12-24T15:00:00Z', createdAt: '2026-10-01T15:00:00Z', complimentary: false,
  paid: true,
}
const PAYMENT = {
  id: 'p1', plan: 'BASIC', amount: '1500.00', currency: 'DOP', approved: false, declineReason: 'Fondos insuficientes',
  createdAt: '2026-12-20T15:00:00Z',
}
const createPage = (items: unknown[]) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: 1 })

const MEMBER = { companyId: 7, companyName: 'Cliente Invitador', role: 'VIEWER', membershipStatus: 'ACTIVE' }

function renderApp(path: string, accessToken = GRANTED, companies: unknown[] = []) {
  vi.mocked(initAuth).mockImplementation(async (store) => { store.dispatch(tokenReceived(accessToken)); return true })
  const user = { id: 'u1', firstName: 'Paula', lastName: 'Plataforma', email: 'paula@example.com' }
  const queries: string[] = []
  server.use(
    http.post(apiUrl('/users/me/bootstrap'), () => ok(user)),
    http.get(apiUrl('/users/me'), () => ok(user)),
    http.get(apiUrl('/users/me/companies'), () => ok(companies)),
    http.get(apiUrl('/users/me/invitations'), () => ok([])),
    http.get(apiUrl('/platform/companies'), ({ request }) => { queries.push(new URL(request.url).search); return ok(createPage([COMPANY])) }),
    http.get(apiUrl('/platform/payments'), ({ request }) => {
      queries.push(new URL(request.url).search)
      return ok(createPage([{ companyId: 2, companyName: 'Comercial Demo', payment: PAYMENT }]))
    }),
    http.get(apiUrl('/platform/summary'), () => ok({
      currency: 'DOP', statuses: { ACTIVE: 7, TRIAL: 5, PAST_DUE: 1, READ_ONLY: 2, CANCELED: 0, SUSPENDED: 0 }, expectedMonthly: '19500.00',
      months: [
        { month: '2026-11', newCompanies: 4, cancellations: 1, collected: '9000.00' },
        { month: '2026-12', newCompanies: 3, cancellations: 0, collected: '12500.00' },
      ],
      finishedTrials: 8, convertedTrials: 6, endingTrials: 2, failedRenewals: 1,
    })),
  )
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  render(<Provider store={makeStore()}><RouterProvider router={router} /></Provider>)
  return { router, queries }
}

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => { cleanup(); server.resetHandlers(); vi.clearAllMocks(); sessionStorage.clear() })
afterAll(() => server.close())

describe('access to the platform panel', () => {
  it('reads the role and the verification code from the token', () => {
    expect(platformAccessOf(GRANTED)).toBe('granted')
    expect(platformAccessOf(WITHOUT_CODE)).toBe('code-required')
    expect(platformAccessOf(createToken(ROLE))).toBe('code-required')
    expect(platformAccessOf(REGULAR)).toBe('none')
    for (const invalid of [null, '', 'token', 'a.%%%.c', `h.${btoa('null')}.s`, createToken({ realm_access: 'PLATFORM_ADMIN' })]) {
      expect(platformAccessOf(invalid)).toBe('none')
    }
  })

  it('without the role the address does not exist and the welcome page does not mention it', async () => {
    renderApp('/platform/companies', REGULAR)
    expect(await screen.findByText('Página no encontrada')).toBeTruthy()
    cleanup()
    renderApp('/', REGULAR)
    expect(await screen.findByText('Registrar mi empresa')).toBeTruthy()
    expect(screen.queryByText('Panel de plataforma')).toBeNull()
  })

  it('with the role but without the code it asks to log in again and shows no data', async () => {
    const { queries } = renderApp('/platform/companies', WITHOUT_CODE)
    await userEvent.click(await screen.findByRole('button', { name: 'Iniciar sesión de nuevo' }))
    expect(loginWithCode).toHaveBeenCalledOnce()
    expect(queries).toEqual([])
    expect(sessionStorage.getItem('sanigest.platform')).toBe('1')
  })

  it('a SaniGest account goes straight to the panel and cannot register companies', async () => {
    const { router } = renderApp('/')
    expect(await screen.findByRole('heading', { name: 'Resumen' })).toBeTruthy()
    expect(router.state.location.pathname).toBe('/platform/summary')
    expect(screen.queryByLabelText('Empresa')).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: /Menú de usuario/ }))
    expect(screen.queryByRole('link', { name: 'Mis empresas' })).toBeNull()
    cleanup()

    const direct = renderApp('/companies/new')
    expect(await screen.findByRole('heading', { name: 'Resumen' })).toBeTruthy()
    expect(direct.router.state.location.pathname).toBe('/platform/summary')
  })

  it('if invited to a company they can choose, but not register another', async () => {
    const { router } = renderApp('/', GRANTED, [MEMBER])
    expect(await screen.findByText('Cliente Invitador')).toBeTruthy()
    expect(screen.queryByText(/^Registrar/)).toBeNull()
    await userEvent.click(screen.getByRole('link', { name: /Panel de plataforma/ }))
    expect(await screen.findByRole('heading', { name: 'Resumen' })).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: /Menú de usuario/ }))
    await userEvent.click(screen.getByRole('link', { name: 'Mis empresas' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/welcome'))
    expect(sessionStorage.getItem('sanigest.platform')).toBeNull()
  })

  it('on returning from Keycloak it goes back to the panel even with companies', async () => {
    sessionStorage.setItem('sanigest.platform', '1')
    const { router } = renderApp('/', GRANTED, [MEMBER])
    expect(await screen.findByRole('heading', { name: 'Resumen' })).toBeTruthy()
    expect(router.state.location.pathname).toBe('/platform/summary')
  })
})

describe('panel screens', () => {
  it('the overview shows companies, revenue and conversion, and links to each list', async () => {
    renderApp('/platform/summary')
    const companies = await screen.findByRole('region', { name: 'Empresas' })
    expect(within(companies).getByRole('link', { name: /Vencidas\s*2/ }).getAttribute('href')).toBe('/platform/companies?status=READ_ONLY')
    const money = screen.getByRole('region', { name: 'Ingresos y pruebas' })
    expect(within(money).getByText('RD$ 19,500.00')).toBeTruthy()
    expect(within(money).getByText('RD$ 12,500.00')).toBeTruthy()
    expect(within(money).getByText('75%')).toBeTruthy()
    expect(within(money).getByText('6 de 8 pruebas terminadas')).toBeTruthy()
    const rows = within(screen.getByRole('table')).getAllByRole('row')
    expect(rows[1].textContent).toContain('Diciembre 2026')
  })

  it('the companies show their usage and are filtered on the server', async () => {
    const { queries } = renderApp('/platform/companies')
    const row = (await screen.findByText('Comercial Demo')).closest('tr') as HTMLElement
    expect(row.textContent).toContain('401-00755-1')
    expect(row.textContent).toContain('1,250 de 2,000')
    expect(row.textContent).toContain('Pago pendiente')
    await userEvent.selectOptions(screen.getByLabelText('Estado'), 'Vencida')
    await userEvent.selectOptions(screen.getByLabelText('Plan'), 'Pro')
    await waitFor(() => expect(queries.at(-1)).toBe('?size=20&status=READ_ONLY&plan=PRO'))
  })

  it('the detail page is not requested until the reason is typed, and it is sent', async () => {
    const reasons: unknown[] = []
    renderApp('/platform/companies/2')
    server.use(http.post(apiUrl('/platform/companies/2/open'), async ({ request }) => {
      reasons.push(await request.json())
      return ok({
        company: { ...COMPANY, invoices: { used: null, max: 300 } }, legalName: 'Comercial Demo SRL',
        email: 'contacto@example.com', payments: [PAYMENT],
      })
    }))
    const button = await screen.findByRole('button', { name: 'Ver ficha' })
    expect((button as HTMLButtonElement).disabled).toBe(true)
    await userEvent.type(screen.getByLabelText(/^Motivo/), '  abc  ')
    expect((button as HTMLButtonElement).disabled).toBe(true)
    await userEvent.clear(screen.getByLabelText(/^Motivo/))
    await userEvent.type(screen.getByLabelText(/^Motivo/), 'Reclamó un cobro ')
    expect(reasons).toEqual([])
    await userEvent.click(button)
    expect(await screen.findByText('Comercial Demo SRL')).toBeTruthy()
    expect(reasons).toEqual([{ reason: 'Reclamó un cobro' }])
    expect(screen.getByText('No disponible')).toBeTruthy()
    expect(screen.getByText('Fondos insuficientes')).toBeTruthy()
  })

  it('if the detail page cannot be opened, it explains why and keeps the reason', async () => {
    renderApp('/platform/companies/9')
    server.use(http.post(apiUrl('/platform/companies/9/open'), () => fail(404, 'Empresa no encontrada')))
    await userEvent.type(await screen.findByLabelText(/^Motivo/), 'Soporte')
    await userEvent.click(screen.getByRole('button', { name: 'Ver ficha' }))
    expect(await screen.findByRole('alert')).toBeTruthy()
    expect((screen.getByLabelText(/^Motivo/) as HTMLTextAreaElement).value).toBe('Soporte')
  })

  it('grants Pro at no cost with a reason and shows it on the detail page', async () => {
    const bodies: unknown[] = []
    const detail = { company: COMPANY, legalName: 'Mi Empresa SRL', email: 'contacto@example.com', payments: [] }
    renderApp('/platform/companies/2')
    server.use(
      http.post(apiUrl('/platform/companies/2/open'), () => ok(detail)),
      http.put(apiUrl('/platform/companies/2/complimentary'), async ({ request }) => {
        const body = await request.json() as { complimentary: boolean }
        bodies.push(body)
        return ok({ ...detail, company: { ...COMPANY, complimentary: body.complimentary, plan: 'PRO', status: 'ACTIVE' } })
      }),
    )
    await userEvent.type(await screen.findByLabelText(/^Motivo/), 'Revisar mi empresa')
    await userEvent.click(screen.getByRole('button', { name: 'Ver ficha' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Dar Pro sin costo' }))
    const dialog = screen.getByRole('dialog')
    const confirm = within(dialog).getByRole('button', { name: 'Dar Pro sin costo' })
    expect((confirm as HTMLButtonElement).disabled).toBe(true)
    await userEvent.type(within(dialog).getByLabelText(/^Motivo/), ' Empresa propia ')
    await userEvent.click(confirm)
    expect(await screen.findByText('Sin costo: no vence ni se cobra')).toBeTruthy()
    expect(bodies).toEqual([{ complimentary: true, reason: 'Empresa propia' }])
    expect(screen.queryByText('Fin del periodo')).toBeNull()
    expect(screen.getByRole('button', { name: 'Quitar Pro sin costo' })).toBeTruthy()
  })

  it('extends the trial to a later date and with a reason', async () => {
    const bodies: unknown[] = []
    const inDays = (days: number) => new Date(Date.now() + days * 86_400_000).toISOString()
    const trial = { ...COMPANY, status: 'TRIAL', paid: false, autoRenew: false, failedRenewals: 0, periodEnd: inDays(5) }
    const detail = { company: trial, legalName: 'Comercial Demo SRL', email: 'contacto@example.com', payments: [] }
    renderApp('/platform/companies/2')
    server.use(
      http.post(apiUrl('/platform/companies/2/open'), () => ok(detail)),
      http.put(apiUrl('/platform/companies/2/trial'), async ({ request }) => { bodies.push(await request.json()); return ok(detail) }),
    )
    await userEvent.type(await screen.findByLabelText(/^Motivo/), 'Pidió más días')
    await userEvent.click(screen.getByRole('button', { name: 'Ver ficha' }))
    expect(await screen.findByText('Fin de la prueba')).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: 'Extender la prueba' }))
    const dialog = screen.getByRole('dialog')
    await userEvent.type(within(dialog).getByLabelText(/^Motivo/), 'Pidió más días')
    const date = within(dialog).getByLabelText(/^Nueva fecha de fin/) as HTMLInputElement
    const confirm = within(dialog).getByRole('button', { name: 'Extender' }) as HTMLButtonElement
    const suggested = date.value
    expect(suggested).toBe(addDays(todayIso(), 20))
    fireEvent.change(date, { target: { value: addDays(todayIso(), 91) } })
    expect(confirm.disabled).toBe(true)
    fireEvent.change(date, { target: { value: suggested } })
    await userEvent.click(confirm)
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(bodies).toEqual([{ endsOn: suggested, reason: 'Pidió más días' }])
  })

  it('suspends and reactivates; when suspended it only offers reactivating', async () => {
    const bodies: unknown[] = []
    const detail = { company: COMPANY, legalName: 'Comercial Demo SRL', email: 'contacto@example.com', payments: [] }
    renderApp('/platform/companies/2')
    server.use(
      http.post(apiUrl('/platform/companies/2/open'), () => ok(detail)),
      http.put(apiUrl('/platform/companies/2/suspension'), async ({ request }) => {
        const body = await request.json() as { suspended: boolean }
        bodies.push(body)
        return ok({ ...detail, company: { ...COMPANY, status: body.suspended ? 'SUSPENDED' : 'ACTIVE' } })
      }),
    )
    await userEvent.type(await screen.findByLabelText(/^Motivo/), 'Revisar un reclamo')
    await userEvent.click(screen.getByRole('button', { name: 'Ver ficha' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Suspender empresa' }))
    expect(screen.queryByRole('button', { name: 'Extender la prueba' })).toBeNull()
    await userEvent.type(within(screen.getByRole('dialog')).getByLabelText(/^Motivo/), 'Uso indebido')
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Suspender' }))
    expect(await screen.findByText('Suspendida')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Dar Pro sin costo' })).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: 'Reactivar empresa' }))
    await userEvent.type(within(screen.getByRole('dialog')).getByLabelText(/^Motivo/), 'Se resolvió')
    await userEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Reactivar' }))
    expect(await screen.findByText('Activa')).toBeTruthy()
    expect(bodies).toEqual([{ suspended: true, reason: 'Uso indebido' }, { suspended: false, reason: 'Se resolvió' }])
  })

  it('subscriptions: charges with their rejection reason and the companies to review', async () => {
    const { queries } = renderApp('/platform/subscriptions')
    expect(await screen.findByText('Fondos insuficientes')).toBeTruthy()
    await userEvent.selectOptions(screen.getByLabelText('Resultado'), 'Rechazados')
    await waitFor(() => expect(queries.at(-1)).toBe('?size=20&result=DECLINED'))
    await userEvent.click(screen.getByRole('tab', { name: 'Renovaciones fallidas' }))
    await waitFor(() => expect(queries.at(-1)).toBe('?size=20&situation=RENEWAL_FAILED'))
    expect(await screen.findByRole('columnheader', { name: 'Queda en solo lectura' })).toBeTruthy()
    expect(await screen.findByText('25/12/2026')).toBeTruthy()
  })

  it('the log says who, what and why', async () => {
    renderApp('/platform/accesses')
    server.use(http.get(apiUrl('/platform/accesses'), () => ok(createPage([
      { id: 'a1', occurredAt: '2026-12-25T15:00:00Z', actorEmail: 'paula@example.com', action: 'COMPANY_OPENED', companyId: 2, companyName: 'Comercial Demo', reason: 'Reclamó un cobro' },
      { id: 'a2', occurredAt: '2026-12-25T14:00:00Z', actorEmail: 'paula@example.com', action: 'SUMMARY_VIEWED', companyId: null, companyName: null, reason: null },
    ]))))
    expect(await screen.findByText('Abrió la ficha de Comercial Demo')).toBeTruthy()
    expect(screen.getByText('Reclamó un cobro')).toBeTruthy()
    expect(screen.getByText('Vio el resumen')).toBeTruthy()
  })
})
