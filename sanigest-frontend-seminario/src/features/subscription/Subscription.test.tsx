// @vitest-environment jsdom
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { mockActorBackend, renderAt } from '@/features/team/support/renderTeam'
import { apiUrl, fail, ok, server } from '@/test/server'
import type { SubscriptionBody } from './model/types'
import { ChoosePlanPage } from './ChoosePlanPage'
import { SubscriptionBanner } from './SubscriptionBanner'
import { SubscriptionTab } from './SubscriptionTab'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

const OWNER = ['COMPANY_READ', 'SUBSCRIPTION_READ', 'SUBSCRIPTION_MANAGE']
const inDays = (days: number) => new Date(Date.now() + days * 86_400_000).toISOString()

const TRIAL: SubscriptionBody = {
  companyId: 1, plan: 'PRO', nextPlan: 'PRO', status: 'TRIAL', periodEnd: inDays(20), graceUntil: inDays(25),
  autoRenew: false, card: null, paymentsAvailable: true, currency: 'DOP', payments: [],
  activeUsers: 5, assistantQuestionsUsed: 12, upgradePrice: null, complimentary: false, suspensionReason: null,
  plans: [
    { code: 'BASIC', price: '1500.00', maxUsers: 3, maxInvoicesPerMonth: 300, assistantQuestionsPerMonth: 30 },
    { code: 'PRO', price: '3500.00', maxUsers: 15, maxInvoicesPerMonth: 2000, assistantQuestionsPerMonth: 500 },
  ],
}
const ACTIVE: SubscriptionBody = { ...TRIAL, status: 'ACTIVE', autoRenew: true, card: { brand: 'Visa', last4: '4242' } }

/** Backend mínimo con estado: rechaza `DECLINED` y activa con cualquier otra tarjeta. */
function mockSubscription(initial: SubscriptionBody) {
  let current = initial
  server.use(
    http.get(apiUrl('/companies/1/subscription'), () => ok(current)),
    http.post(apiUrl('/companies/1/subscription/checkouts'), async ({ request }) => {
      const { plan } = await request.json() as { plan: string }
      const upgrade = current.upgradePrice !== null
      return ok({
        checkoutId: 'c-1', plan, amount: current.upgradePrice ?? '1500.00', currency: 'DOP', provider: 'SIMULATED', expiresAt: inDays(1), upgrade,
      }, 201)
    }),
    http.post(apiUrl('/companies/1/subscription/checkouts/c-1/confirm'), async ({ request }) => {
      const { result } = await request.json() as { result: string }
      if (result === 'DECLINED') return ok({ approved: false, declineReason: 'Fondos insuficientes', subscription: current })
      const plan = current.upgradePrice === null ? 'BASIC' : 'PRO'
      current = { ...ACTIVE, plan, nextPlan: plan }
      return ok({ approved: true, declineReason: null, subscription: current })
    }),
    http.put(apiUrl('/companies/1/subscription/renewal'), async ({ request }) => {
      const { autoRenew, plan } = await request.json() as { autoRenew: boolean; plan: 'BASIC' | 'PRO' }
      current = { ...current, autoRenew, nextPlan: plan }
      return ok(current)
    }),
  )
}

const renderTab = () => renderAt('/team/subscription', '/team/subscription', <SubscriptionTab />)

describe('SubscriptionTab', () => {
  it('con Pro sin pagar no ofrece pagar, cancelar ni cambiar de plan', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription({ ...ACTIVE, autoRenew: false, card: null, complimentary: true })
    renderTab()
    expect(await screen.findByText(/No vence y no se te cobrará/)).toBeTruthy()
    expect(screen.queryByRole('button', { name: /Pagar|renovación|Pasar a/ })).toBeNull()
    expect(screen.queryByRole('heading', { name: 'Planes' })).toBeNull()
    expect(screen.queryByText('Fin del periodo')).toBeNull()
  })

  it('un rechazo permite pagar con otra tarjeta, y el pago vuelve a pedir los permisos', async () => {
    const calls = mockActorBackend('OWNER', OWNER)
    mockSubscription(TRIAL)
    renderTab()
    expect(await screen.findByText('Prueba gratis')).toBeTruthy()
    await userEvent.click(await screen.findByRole('button', { name: 'Pagar plan Básico' }))

    const dialog = await screen.findByRole('dialog', { name: 'Pago simulado' })
    await userEvent.click(within(dialog).getByRole('radio', { name: /Tarjeta rechazada/ }))
    await userEvent.click(within(dialog).getByRole('button', { name: /^Pagar/ }))
    expect((await within(dialog).findByRole('alert')).textContent).toContain('Fondos insuficientes')

    const before = calls.permissions
    await userEvent.click(within(dialog).getByRole('radio', { name: /Tarjeta aprobada/ }))
    await userEvent.click(within(dialog).getByRole('button', { name: /^Pagar/ }))
    expect(await screen.findByText('Activa')).toBeTruthy()
    expect(screen.getByText('Visa terminada en 4242')).toBeTruthy()
    expect(screen.queryByRole('dialog', { name: 'Pago simulado' })).toBeNull()
    await waitFor(() => expect(calls.permissions).toBeGreaterThan(before))
  })

  it('cambia el plan de la próxima renovación, la cancela y la reactiva', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription(ACTIVE)
    renderTab()
    await userEvent.click(await screen.findByRole('button', { name: 'Cambiar a Básico al renovar' }))
    expect(await screen.findByText(/Se renueva automáticamente .* con el plan Básico/)).toBeTruthy()

    await userEvent.click(screen.getByRole('button', { name: 'Cancelar renovación' }))
    const dialog = await screen.findByRole('dialog', { name: 'Cancelar renovación' })
    await userEvent.click(within(dialog).getByRole('button', { name: 'Cancelar renovación' }))
    expect(await screen.findByText(/Cancelaste la renovación/)).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: 'Reactivar renovación' }))
    expect(await screen.findByText(/Se renueva automáticamente/)).toBeTruthy()
  })

  it('muestra el consumo y pasa de Básico a Pro pagando solo la diferencia', async () => {
    mockActorBackend('OWNER', [...OWNER, 'SALES_READ'])
    mockSubscription({ ...ACTIVE, plan: 'BASIC', nextPlan: 'BASIC', activeUsers: 3, upgradePrice: '1000.00' })
    server.use(http.get(apiUrl('/companies/1/invoices/usage'), () => ok({ used: 290, max: 300 })))
    renderTab()
    expect(await screen.findByText('290 de 300')).toBeTruthy()
    expect(screen.getByText('3 de 3')).toBeTruthy()
    expect(screen.getByText('12 de 30')).toBeTruthy()

    await userEvent.click(screen.getByRole('button', { name: /Pasar a Pro ahora por .*1,000\.00/ }))
    const dialog = await screen.findByRole('dialog', { name: 'Pago simulado' })
    expect(dialog.textContent).toContain('la diferencia por lo que queda del periodo')
    await userEvent.click(within(dialog).getByRole('button', { name: /^Pagar/ }))
    await waitFor(() => expect(screen.queryByRole('button', { name: /Pasar a Pro/ })).toBeNull())
    expect(screen.getByText('290 de 2,000')).toBeTruthy()
  })

  it('avisa qué implica pagar el Básico durante la prueba', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription(TRIAL)
    renderTab()
    expect(await screen.findByText(/límites se aplican desde hoy.*5 usuarios: nadie pierde el acceso/)).toBeTruthy()
  })

  it('un administrador la ve, pero no puede pagar', async () => {
    mockActorBackend('ADMIN', ['COMPANY_READ', 'SUBSCRIPTION_READ'])
    mockSubscription(TRIAL)
    renderTab()
    expect(await screen.findByText(/Solo el propietario/)).toBeTruthy()
    expect(screen.queryByRole('button', { name: /Pagar/ })).toBeNull()
  })
})

it('una empresa suspendida lo explica y no ofrece pagar', async () => {
  mockActorBackend('OWNER', OWNER)
  mockSubscription({ ...ACTIVE, status: 'SUSPENDED', suspensionReason: 'Uso indebido' })
  renderTab()
  expect(await screen.findByText(/^Motivo: Uso indebido\. Puedes consultar/)).toBeTruthy()
  expect(screen.getByText('Suspendida')).toBeTruthy()
  expect(screen.queryByRole('heading', { name: 'Planes' })).toBeNull()
  expect(screen.queryByRole('button')).toBeNull()
})

describe('SubscriptionBanner', () => {
  const renderBanner = () => renderAt('/', '/', <><SubscriptionBanner /><p>Contenido</p></>)

  it('suspendida: no dice que venció', async () => {
    server.use(http.get(apiUrl('/companies/1/permissions/me'), () =>
      ok({ companyId: 1, membershipId: 'm', role: 'OWNER', permissions: OWNER, readOnly: true })))
    mockSubscription({ ...ACTIVE, status: 'SUSPENDED', suspensionReason: 'Uso indebido' })
    renderBanner()
    expect(await screen.findByText('SaniGest suspendió esta empresa')).toBeTruthy()
    expect(screen.getByRole('alert').textContent).toContain('Motivo: Uso indebido.')
    expect(screen.queryByText(/venció/)).toBeNull()

    const bodies: unknown[] = []
    server.use(
      http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
      http.post(apiUrl('/companies/1/subscription/support'), async ({ request }) => {
        bodies.push(await request.json())
        return bodies.length === 1 ? fail(429, 'No se pudo procesar', 'Ya envió un mensaje hace poco') : ok({}, 202)
      }),
    )
    await userEvent.click(screen.getByRole('button', { name: 'Contactar a SaniGest' }))
    const dialog = screen.getByRole('dialog')
    const send = within(dialog).getByRole('button', { name: 'Enviar' }) as HTMLButtonElement
    await userEvent.type(within(dialog).getByLabelText(/^Mensaje/), 'Hola')
    expect(send.disabled).toBe(true)
    await userEvent.type(within(dialog).getByLabelText(/^Mensaje/), ', ¿qué pasó?')
    await userEvent.click(send)
    expect(await within(dialog).findByText('Ya envió un mensaje hace poco')).toBeTruthy()
    await userEvent.click(send)
    expect((await screen.findByText(/^Mensaje enviado/)).textContent).toContain('Te responderemos a')
    expect(bodies).toEqual([{ message: 'Hola, ¿qué pasó?' }, { message: 'Hola, ¿qué pasó?' }])
    expect(screen.queryByRole('button', { name: 'Contactar a SaniGest' })).toBeNull()
  })

  it('avisa del solo lectura a un cajero sin consultar la suscripción', async () => {
    server.use(http.get(apiUrl('/companies/1/permissions/me'), () =>
      ok({ companyId: 1, membershipId: 'm', role: 'CASHIER', permissions: ['COMPANY_READ'], readOnly: true })))
    renderBanner()
    expect((await screen.findByRole('alert')).textContent).toContain('Avisa al propietario')
  })

  it('avisa cuando la prueba está por terminar', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription({ ...TRIAL, periodEnd: inDays(3) })
    renderBanner()
    expect(await screen.findByText(/Tu prueba gratis termina/)).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Ver suscripción' }).getAttribute('href')).toBe('/team/subscription')
  })

  it('con la prueba recién empezada solo indica los días que quedan', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription(TRIAL)
    renderBanner()
    expect(await screen.findByText(/Prueba Pro: quedan 20 días/)).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Ver planes' }).getAttribute('href')).toBe('/team/subscription')
    expect(screen.queryByText(/Tu prueba gratis termina/)).toBeNull()
  })
})

describe('ChoosePlanPage', () => {
  const renderChoice = () => renderAt('/companies/plan', '/companies/plan', <ChoosePlanPage />)

  it('la prueba gratis no pide tarjeta: entra directo', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription({ ...TRIAL, periodEnd: inDays(30) })
    const { router } = renderChoice()
    expect(await screen.findByRole('heading', { name: 'Prueba gratis de 30 días' })).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: 'Empezar prueba gratis' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
  })

  it('un rechazo no saca de la pantalla; al pagar entra', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription(TRIAL)
    const { router } = renderChoice()
    await userEvent.click(await screen.findByRole('button', { name: 'Pagar plan Básico' }))
    const dialog = await screen.findByRole('dialog', { name: 'Pago simulado' })
    await userEvent.click(within(dialog).getByRole('radio', { name: /Tarjeta rechazada/ }))
    await userEvent.click(within(dialog).getByRole('button', { name: /^Pagar/ }))
    expect((await within(dialog).findByRole('alert')).textContent).toContain('Fondos insuficientes')
    expect(router.state.location.pathname).toBe('/companies/plan')
    await userEvent.click(within(dialog).getByRole('radio', { name: /Tarjeta aprobada/ }))
    await userEvent.click(within(dialog).getByRole('button', { name: /^Pagar/ }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
  })

  it('un RNC que ya usó su prueba solo puede pagar o entrar en solo lectura', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription({ ...TRIAL, status: 'READ_ONLY' })
    renderChoice()
    expect(await screen.findByText(/ya usó su prueba/)).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Empezar prueba gratis' })).toBeNull()
    expect(screen.getByRole('button', { name: 'Pagar plan Pro' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Entrar sin pagar' }).getAttribute('href')).toBe('/')
  })

  it('sin pasarela de pago no hay nada que elegir', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription({ ...TRIAL, paymentsAvailable: false })
    const { router } = renderChoice()
    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
  })
})
