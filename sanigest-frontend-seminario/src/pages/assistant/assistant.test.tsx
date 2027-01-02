// @vitest-environment jsdom
import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { CAPABILITIES, createAssistantHandlers } from '@/mocks/assistant'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'
import { Assistant } from '@/components/assistant/Assistant'
import { historyOf, type Exchange } from '@/types/assistant'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => vi.stubEnv('VITE_FEATURE_ASSISTANT', 'true'))
afterEach(() => { server.resetHandlers(); vi.unstubAllEnvs() })
afterAll(() => server.close())

const ASK = apiUrl('/companies/:id/assistant/ask')

function setup(permissions = ['ASSISTANT_USE']) {
  server.use(permissionsHandler({ 1: permissions, 2: permissions }), ...createAssistantHandlers({ latency: 0 }))
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter([{ path: '*', element: <Assistant /> }])
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { store, router, user: userEvent.setup() }
}

async function openPanel(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('button', { name: 'Asistente' }))
  const panel = screen.getByRole('dialog', { name: 'Asistente' })
  await within(panel).findByRole('button', { name: 'Buscar una factura' })
  return panel
}
const getInput = () => screen.getByLabelText('Tu pregunta') as HTMLTextAreaElement

describe('Assistant', () => {
  it('does not appear with the flag off', async () => {
    vi.stubEnv('VITE_FEATURE_ASSISTANT', 'false')
    const { store } = setup()
    await waitFor(() => expect(JSON.stringify(store.getState())).toContain('ASSISTANT_USE'))
    expect(screen.queryByRole('button', { name: 'Asistente' })).toBeNull()
  })

  it('suggests questions on opening and answers with the link to the screen', async () => {
    const { user, router } = setup()
    const panel = await openPanel(user)
    expect(document.activeElement).toBe(getInput())
    await user.click(within(panel).getByRole('button', { name: '¿Qué facturas están vencidas?' }))
    expect(await within(panel).findByText('Hay 2 facturas vencidas por RD$ 3,540.00.')).toBeTruthy()
    await user.click(within(panel).getByRole('link', { name: 'Ver cuentas vencidas' }))
    expect(router.state.location.pathname + router.state.location.search).toBe('/receivables?status=OVERDUE')
    expect(within(panel).getByText('Hay 2 facturas vencidas por RD$ 3,540.00.')).toBeTruthy()
  })

  it('a refusal always brings alternatives, and the incomplete one is left typed in to be completed', async () => {
    const { user } = setup()
    const panel = await openPanel(user)
    await user.type(getInput(), '¿Cuánto vendimos hoy?{Enter}')
    expect(await within(panel).findByText('Tu rol no incluye las ventas de la empresa.')).toBeTruthy()
    await user.click(within(panel).getByRole('button', { name: 'Buscar una factura' }))
    expect(getInput().value).toBe('Busca la factura FAC-')
    expect(document.activeElement).toBe(getInput())
    expect(getInput().selectionStart).toBe('Busca la factura FAC-'.length)
    await user.type(getInput(), '000012')
    expect(getInput().value).toBe('Busca la factura FAC-000012')
  })

  it('"¿Qué puedo preguntar?" shows every topic of the role at any time', async () => {
    const { user } = setup()
    const panel = await openPanel(user)
    await user.type(getInput(), 'hola{Enter}')
    await within(panel).findByText(/2 facturas vencidas/)
    await user.click(within(panel).getByRole('button', { name: '¿Qué puedo preguntar?' }))
    for (const topic of CAPABILITIES.topics) expect(within(panel).getByRole('heading', { name: topic.name })).toBeTruthy()
    await user.click(within(panel).getByRole('button', { name: '¿Qué puedo preguntar?' }))
    expect(within(panel).queryByRole('heading', { name: 'Facturas' })).toBeNull()
  })

  it('sends the previous context, blocks while answering and does not send empty text', async () => {
    const { user } = setup()
    const bodies: unknown[] = []
    let releaseResponse = () => {}
    const gate = new Promise<void>((resolve) => { releaseResponse = resolve })
    server.use(http.post(ASK, async ({ request }) => {
      bodies.push(await request.json())
      await gate
      return ok({ answer: `R${bodies.length}`, outcome: 'ANSWERED', links: [], suggestions: [] })
    }))
    const panel = await openPanel(user)
    const send = within(panel).getByRole('button', { name: 'Enviar pregunta' }) as HTMLButtonElement
    expect(send.disabled).toBe(true)
    await user.type(getInput(), 'uno{Shift>}{Enter}{/Shift}dos')
    await user.click(send)
    await user.type(getInput(), 'tres{Enter}')
    expect(within(panel).getByText('Consultando…')).toBeTruthy()
    expect(getInput().value).toBe('tres')
    releaseResponse()
    await within(panel).findByText('R1')
    await user.type(getInput(), '{Enter}')
    await within(panel).findByText('R2')
    expect(bodies).toEqual([
      { question: 'uno\ndos', history: [] },
      { question: 'tres', history: [{ author: 'USER', text: 'uno\ndos' }, { author: 'ASSISTANT', text: 'R1' }] },
    ])
  })

  it('shows the question limit and allows retrying in the same place', async () => {
    const { user } = setup()
    server.use(http.post(ASK, () => fail(429, 'Demasiadas solicitudes', 'Espera un minuto'), { once: true }))
    const panel = await openPanel(user)
    await user.type(getInput(), 'hola{Enter}')
    expect(await within(panel).findByText(/Espera un minuto/)).toBeTruthy()
    await user.click(within(panel).getByRole('button', { name: 'Reintentar' }))
    await within(panel).findByText(/2 facturas vencidas/)
    expect(within(panel).queryByText(/Espera un minuto/)).toBeNull()
    expect(within(panel).getAllByText('hola')).toHaveLength(1)
  })

  it('without a configured provider it says so and does not allow asking', async () => {
    const { user } = setup()
    server.use(http.get(apiUrl('/companies/:id/assistant/capabilities'), () => ok({ ...CAPABILITIES, available: false })))
    const panel = await openPanel(user)
    expect(within(panel).getByText(/no está disponible en este momento/)).toBeTruthy()
    await user.type(getInput(), 'hola')
    expect((within(panel).getByRole('button', { name: 'Enviar pregunta' }) as HTMLButtonElement).disabled).toBe(true)
  })

  it('shows the answer as text, without interpreting HTML', async () => {
    const { user } = setup()
    server.use(http.post(ASK, () => ok({ answer: '<img src=x alt="mal">', outcome: 'ANSWERED', links: [], suggestions: [] })))
    const panel = await openPanel(user)
    await user.type(getInput(), 'hola{Enter}')
    expect(await within(panel).findByText('<img src=x alt="mal">')).toBeTruthy()
    expect(within(panel).queryByRole('img')).toBeNull()
  })

  it('closes without breaking the app when scrollIntoView returns a promise (recent Chrome and Edge)', async () => {
    const scroll = vi.fn(() => Promise.resolve())
    Element.prototype.scrollIntoView = scroll as unknown as Element['scrollIntoView']
    try {
      const { user } = setup()
      const panel = await openPanel(user)
      await user.type(getInput(), 'hola{Enter}')
      await within(panel).findByText(/2 facturas vencidas/)
      expect(scroll).toHaveBeenCalled()
      await user.keyboard('{Escape}')
      expect(screen.getByRole('button', { name: 'Asistente' })).toBeTruthy()
    } finally {
      Reflect.deleteProperty(Element.prototype, 'scrollIntoView')
    }
  })

  it('Escape closes and returns the focus without losing the conversation; switching company clears it', async () => {
    const { user, store } = setup()
    await openPanel(user)
    await user.type(getInput(), 'hola{Enter}')
    await screen.findByText(/2 facturas vencidas/)
    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).toBeNull()
    const launcher = screen.getByRole('button', { name: 'Asistente' })
    expect(document.activeElement).toBe(launcher)
    await user.click(launcher)
    expect(screen.getByText(/2 facturas vencidas/)).toBeTruthy()
    act(() => { store.dispatch(companySelected(2)) })
    await openPanel(user)
    expect(screen.queryByText(/2 facturas vencidas/)).toBeNull()
  })
})

describe('historyOf', () => {
  it('omits what was not answered and respects the server limits', () => {
    const createAnsweredExchange = (id: number): Exchange =>
      ({ id, question: `p${id}`, answer: { answer: 'x'.repeat(5000), outcome: 'ANSWERED', links: [], suggestions: [] } })
    const history = historyOf([...Array.from({ length: 8 }, (_, index) => createAnsweredExchange(index)), { id: 9, question: 'falló', error: 'e' }])
    expect(history).toHaveLength(10)
    expect(history[0]).toEqual({ author: 'USER', text: 'p3' })
    expect(history.every((historyMessage) => historyMessage.text.length <= 4000)).toBe(true)
  })
})
