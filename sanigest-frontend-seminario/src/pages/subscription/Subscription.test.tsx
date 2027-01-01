// @vitest-environment jsdom
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { mockActorBackend, renderAt } from '@/test/renderTeam'
import { apiUrl, fail, ok, server } from '@/test/server'
import type { SubscriptionBody } from '@/types/subscription'
import { ChoosePlanPage } from './ChoosePlanPage'
import { SubscriptionBanner } from '@/components/subscription/SubscriptionBanner'
import { SubscriptionTab } from '@/components/subscription/SubscriptionTab'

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

/** Minimal stateful backend: it rejects `DECLINED` and activates with any other card. */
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
  it('with unpaid Pro it does not offer paying, cancelling or changing plan', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription({ ...ACTIVE, autoRenew: false, card: null, complimentary: true })
    renderTab()
    expect(await screen.findByText(/No vence y no se te cobrará/)).toBeTruthy()
    expect(screen.queryByRole('button', { name: /Pagar|renovación|Pasar a/ })).toBeNull()
    expect(screen.queryByRole('heading', { name: 'Planes' })).toBeNull()
    expect(screen.queryByText('Fin del periodo')).toBeNull()
  })

  it('a rejection allows paying with another card, and the payment requests the permissions again', async () => {
    const calls = mockActorBackend('OWNER', OWNER)
    mockSubscription(TRIAL)
    renderTab()
    expect(await screen.findByText('Prueba gratis')).toBeTruthy()
    await userEvent.click(await screen.findByRole('button', { name: 'Pagar plan Básico' }))

    const dialog = await screen.findByRole('dialog', { name: 'Pagar suscripción' })
    await userEvent.click(within(dialog).getByRole('radio', { name: /0002/ }))
    await userEvent.click(within(dialog).getByRole('button', { name: /^Pagar/ }))
    expect((await within(dialog).findByRole('alert')).textContent).toContain('Fondos insuficientes')

    const before = calls.permissions
    await userEvent.click(within(dialog).getByRole('radio', { name: /4242/ }))
    await userEvent.click(within(dialog).getByRole('button', { name: /^Pagar/ }))
    expect(await screen.findByText('Activa')).toBeTruthy()
    expect(screen.getByText('Visa terminada en 4242')).toBeTruthy()
    expect(screen.queryByRole('dialog', { name: 'Pagar suscripción' })).toBeNull()
    await waitFor(() => expect(calls.permissions).toBeGreaterThan(before))
  })

  it("changes the next renewal's plan, cancels it and reactivates it", async () => {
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

  it('shows the usage and goes from Básico to Pro paying only the difference', async () => {
    mockActorBackend('OWNER', [...OWNER, 'SALES_READ'])
    mockSubscription({ ...ACTIVE, plan: 'BASIC', nextPlan: 'BASIC', activeUsers: 3, upgradePrice: '1000.00' })
    server.use(http.get(apiUrl('/companies/1/invoices/usage'), () => ok({ used: 290, max: 300 })))
    renderTab()
    expect(await screen.findByText('290 de 300')).toBeTruthy()
    expect(screen.getByText('3 de 3')).toBeTruthy()
    expect(screen.getByText('12 de 30')).toBeTruthy()

    await userEvent.click(screen.getByRole('button', { name: /Pasar a Pro ahora por .*1,000\.00/ }))
    const dialog = await screen.findByRole('dialog', { name: 'Pagar suscripción' })
    expect(dialog.textContent).toContain('la diferencia por lo que queda del periodo')
    await userEvent.click(within(dialog).getByRole('button', { name: /^Pagar/ }))
    await waitFor(() => expect(screen.queryByRole('button', { name: /Pasar a Pro/ })).toBeNull())
    expect(screen.getByText('290 de 2,000')).toBeTruthy()
  })

  it('warns what paying for Básico during the trial implies', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription(TRIAL)
    renderTab()
    expect(await screen.findByText(/límites se aplican desde hoy.*5 usuarios sin contar a tu contador: nadie pierde el acceso/)).toBeTruthy()
  })

  it('an administrator sees it, but cannot pay', async () => {
    mockActorBackend('ADMIN', ['COMPANY_READ', 'SUBSCRIPTION_READ'])
    mockSubscription(TRIAL)
    renderTab()
    expect(await screen.findByText(/Solo el propietario/)).toBeTruthy()
    expect(screen.queryByRole('button', { name: /Pagar/ })).toBeNull()
  })
})

it('a suspended company explains it and does not offer paying', async () => {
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

  it('suspended: does not say it expired', async () => {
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

  it('warns a cashier about read-only without querying the subscription', async () => {
    server.use(http.get(apiUrl('/companies/1/permissions/me'), () =>
      ok({ companyId: 1, membershipId: 'm', role: 'CASHIER', permissions: ['COMPANY_READ'], readOnly: true })))
    renderBanner()
    expect((await screen.findByRole('alert')).textContent).toContain('Avisa al propietario')
  })

  it('warns when the trial is about to end', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription({ ...TRIAL, periodEnd: inDays(3) })
    renderBanner()
    expect(await screen.findByText(/Tu prueba gratis termina/)).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Ver suscripción' }).getAttribute('href')).toBe('/team/subscription')
  })

  it('with the trial just started it only shows the days left', async () => {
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

  it('the free trial does not ask for a card: goes straight in', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription({ ...TRIAL, periodEnd: inDays(30) })
    const { router } = renderChoice()
    expect(await screen.findByRole('heading', { name: 'Prueba gratis de 30 días' })).toBeTruthy()
    await userEvent.click(screen.getByRole('button', { name: 'Empezar prueba gratis' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
  })

  it('a rejection does not leave the screen; on paying it goes in', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription(TRIAL)
    const { router } = renderChoice()
    await userEvent.click(await screen.findByRole('button', { name: 'Pagar plan Básico' }))
    const dialog = await screen.findByRole('dialog', { name: 'Pagar suscripción' })
    await userEvent.click(within(dialog).getByRole('radio', { name: /0002/ }))
    await userEvent.click(within(dialog).getByRole('button', { name: /^Pagar/ }))
    expect((await within(dialog).findByRole('alert')).textContent).toContain('Fondos insuficientes')
    expect(router.state.location.pathname).toBe('/companies/plan')
    await userEvent.click(within(dialog).getByRole('radio', { name: /4242/ }))
    await userEvent.click(within(dialog).getByRole('button', { name: /^Pagar/ }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
  })

  it('an RNC that already used its trial can only pay or enter in read-only mode', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription({ ...TRIAL, status: 'READ_ONLY' })
    renderChoice()
    expect(await screen.findByText(/ya usó su prueba/)).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Empezar prueba gratis' })).toBeNull()
    expect(screen.getByRole('button', { name: 'Pagar plan Pro' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Entrar sin pagar' }).getAttribute('href')).toBe('/')
  })

  it('without a payment gateway there is nothing to choose', async () => {
    mockActorBackend('OWNER', OWNER)
    mockSubscription({ ...TRIAL, paymentsAvailable: false })
    const { router } = renderChoice()
    await waitFor(() => expect(router.state.location.pathname).toBe('/'))
  })
})
