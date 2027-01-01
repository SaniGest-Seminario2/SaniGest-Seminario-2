// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import { countedProblem, NO_CHANGE, NOTES_REQUIRED, ONLY_DECREASES, stockDifference, type AdjustStockRequest } from '@/services/inventory/stockAdjustments'

/** Stock adjustments and physical count, on the real routes. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true'))
afterEach(() => {
  cleanup()
  server.resetHandlers()
  resetProductsMock()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const ALL = ['PRODUCTS_READ', 'INVENTORY_READ', 'INVENTORY_MANAGE', 'COMPANY_READ']
const PAPER_ID = '00000000-0000-4000-a000-000100000003'
const ADJUSTMENTS = apiUrl('/companies/1/products/stock-adjustments')

function setup(entry: string, permissions = ALL) {
  const sent: { key: string | null; body: AdjustStockRequest }[] = []
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.post(ADJUSTMENTS, async ({ request }) => {
      sent.push({ key: request.headers.get('Idempotency-Key'), body: await request.clone().json() as AdjustStockRequest })
    }),
    ...createProductsHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, sent }
}

/** Another person changes the stock in the meantime. */
async function adjustElsewhere(expectedStock: string, countedStock: string) {
  const response = await fetch(ADJUSTMENTS, {
    method: 'POST', headers: { Authorization: 'Bearer otro', 'Content-Type': 'application/json', 'Idempotency-Key': crypto.randomUUID() },
    body: JSON.stringify({ reason: 'COUNT', notes: null, lines: [{ productId: PAPER_ID, expectedStock, countedStock }] }),
  })
  expect(response.status).toBe(201)
}

const typeInto = (label: string, text: string) => userEvent.type(screen.getByLabelText(label), text)
const getButton = (name: string) => screen.getByRole<HTMLButtonElement>('button', { name })
const getReview = () => screen.getByRole('table', { name: 'Resumen del conteo' })
const cellTexts = (table: HTMLElement) => within(table).getAllByRole('row').slice(1)
  .map((row) => within(row).getAllByRole('cell').slice(0, 4).map((td) => td.textContent))

describe('adjustment rules', () => {
  it('only the count allows no difference; damage and loss only subtract', () => {
    expect(countedProblem('10', '10', 'COUNT', 2)).toBeNull()
    expect(countedProblem('10.0', '10', 'CORRECTION', 2)).toBe(NO_CHANGE)
    expect(countedProblem('11', '10', 'LOSS', 2)).toBe(ONLY_DECREASES)
    expect(countedProblem('11', '10', 'CORRECTION', 2)).toBeNull()
    expect(countedProblem('1.234', '10', 'COUNT', 2)).toBe('Debe tener como máximo 2 decimales')
    expect(countedProblem('1.234', '10.125', 'COUNT', 2)).toBeNull()
    expect([stockDifference('7.5', '10'), stockDifference('12', '10'), stockDifference('10', '10')]).toEqual(['-2.5', '2', '0'])
  })
})

describe('adjusting a product', () => {
  const openAdjustment = async () => {
    await userEvent.click(await screen.findByRole('button', { name: 'Ajustar existencias' }))
    await screen.findByLabelText(/^Existencias reales/)
  }

  it('asks for reason and explanation, and the adjustment stays in the history', async () => {
    const { sent } = setup(`/products/${PAPER_ID}?tab=inventory`)
    await openAdjustment()
    await userEvent.selectOptions(screen.getByLabelText(/^Motivo/), 'DAMAGE')
    await userEvent.type(screen.getByLabelText(/^Existencias reales/), '118')
    await userEvent.click(getButton('Guardar ajuste'))
    expect(await screen.findByText(NOTES_REQUIRED)).toBeTruthy()
    expect(sent).toHaveLength(0)

    await userEvent.type(screen.getByLabelText(/^Explicación/), 'Humedad')
    await userEvent.click(getButton('Guardar ajuste'))
    expect(await screen.findByText('Ajuste AJU-000001 registrado')).toBeTruthy()
    expect(sent[0].body).toEqual({
      reason: 'DAMAGE', notes: 'Humedad', lines: [{ productId: PAPER_ID, expectedStock: '120', countedStock: '118' }],
    })
    await userEvent.click(getButton('Movimientos'))
    const table = await screen.findByRole('table', { name: 'Historial de existencias' })
    await waitFor(() => expect(cellTexts(table).map((row) => row.slice(1))).toEqual([
      ['Ajuste: Daño — Humedad', 'AJU-000001', '−2'], ['Existencia inicial', '—', '+120'],
    ]))
  })

  it('if the stock changed in the meantime, it says so and compares with the new one', async () => {
    const { sent } = setup(`/products/${PAPER_ID}?tab=inventory`)
    await openAdjustment()
    await adjustElsewhere('120', '100')
    await userEvent.selectOptions(screen.getByLabelText(/^Motivo/), 'COUNT')
    await userEvent.type(screen.getByLabelText(/^Existencias reales/), '99')
    await userEvent.click(getButton('Guardar ajuste'))
    expect(await screen.findByText('Las existencias cambiaron a 100 mientras contabas; vuelve a contar')).toBeTruthy()
    await waitFor(() => expect(within(screen.getByRole('dialog')).getByText('100', { selector: 'strong' })).toBeTruthy())
    await userEvent.click(getButton('Guardar ajuste'))
    expect(await screen.findByText('Ajuste AJU-000002 registrado')).toBeTruthy()
    expect(sent.at(-1)?.body.lines[0].expectedStock).toBe('100')
    expect(sent.at(-1)?.key).not.toBe(sent.at(-2)?.key)
  })

  it('without INVENTORY_MANAGE there is no adjustment or count, not through the URL either', async () => {
    const permissions = ALL.filter((part) => part !== 'INVENTORY_MANAGE')
    setup(`/products/${PAPER_ID}?tab=inventory`, permissions)
    await screen.findByText('Stock mínimo')
    expect(screen.queryByRole('button', { name: 'Ajustar existencias' })).toBeNull()
    cleanup()
    setup('/products', permissions)
    await screen.findByRole('table')
    expect(screen.queryByRole('link', { name: 'Conteo físico' })).toBeNull()
    cleanup()
    setup('/products/count', permissions)
    await waitFor(() => expect(screen.queryByLabelText('Buscar producto')).toBeNull())
  })
})

describe('physical count', () => {
  it('registers only what was typed, including from a previous search', async () => {
    const { sent } = setup('/products/count?q=papel')
    await screen.findByLabelText('Contado de Papel bond A4')
    await typeInto('Contado de Papel bond A4', '115')
    await userEvent.clear(screen.getByLabelText('Buscar producto'))
    await typeInto('Buscar producto', 'cartucho')
    await waitFor(() => expect(screen.queryByLabelText('Contado de Papel bond A4')).toBeNull())
    await screen.findByLabelText('Contado de Cartucho de tinta')
    await typeInto('Contado de Cartucho de tinta', '3')
    expect(cellTexts(getReview())).toEqual([
      ['PRO-004 · Papel bond A4', '120', '115', '−5'], ['PRO-005 · Cartucho de tinta', '3', '3', '0'],
    ])
    await userEvent.click(getButton('Registrar conteo'))
    expect(await screen.findByText('Conteo AJU-000001 registrado. Productos contados: 2. Con diferencia: 1.')).toBeTruthy()
    expect(sent[0].body.lines.map((line) => line.countedStock)).toEqual(['115', '3'])
    expect(screen.queryByRole('table', { name: 'Resumen del conteo' })).toBeNull()
  })

  it('an invalid quantity prevents registering; clearing it removes it', async () => {
    setup('/products/count?q=papel')
    await screen.findByLabelText('Contado de Papel bond A4')
    await typeInto('Contado de Papel bond A4', 'x')
    expect(within(getReview()).getByText('Debe ser una cantidad válida, mayor o igual que 0')).toBeTruthy()
    expect(getButton('Registrar conteo').disabled).toBe(true)
    await userEvent.clear(screen.getByLabelText('Contado de Papel bond A4'))
    expect(screen.queryByRole('button', { name: 'Registrar conteo' })).toBeNull()
  })

  it('marks the product that changed and requires counting it again', async () => {
    const { sent } = setup('/products/count?q=papel')
    await screen.findByLabelText('Contado de Papel bond A4')
    await typeInto('Contado de Papel bond A4', '115')
    await adjustElsewhere('120', '100')
    await userEvent.click(getButton('Registrar conteo'))
    expect(await within(getReview()).findByText('Las existencias cambiaron a 100 mientras contabas; vuelve a contar')).toBeTruthy()
    expect(getButton('Registrar conteo').disabled).toBe(true)
    await screen.findByRole('cell', { name: '100' })

    await userEvent.clear(screen.getByLabelText('Contado de Papel bond A4'))
    await typeInto('Contado de Papel bond A4', '98')
    await userEvent.click(getButton('Registrar conteo'))
    expect(await screen.findByText(/^Conteo AJU-000002 registrado/)).toBeTruthy()
    expect(sent.at(-1)?.body.lines[0]).toEqual({ productId: PAPER_ID, expectedStock: '100', countedStock: '98' })
  })

  it('after a 504, repeating uses the same key', async () => {
    const { sent } = setup('/products/count?q=papel')
    await screen.findByLabelText('Contado de Papel bond A4')
    await typeInto('Contado de Papel bond A4', '115')
    let failed = false
    server.use(http.post(ADJUSTMENTS, async ({ request }) => {
      if (failed) return undefined
      failed = true
      sent.push({ key: request.headers.get('Idempotency-Key'), body: await request.clone().json() as AdjustStockRequest })
      return HttpResponse.json({ success: false, message: 'Tiempo agotado', data: null }, { status: 504 })
    }))
    await userEvent.click(getButton('Registrar conteo'))
    expect(await screen.findByText(/^No sabemos si el conteo se registró/)).toBeTruthy()
    await userEvent.click(getButton('Registrar conteo'))
    expect(await screen.findByText(/^Conteo AJU-000001 registrado/)).toBeTruthy()
    expect(sent).toHaveLength(2)
    expect(sent[0]).toEqual(sent[1])
  })

  it('leaving with typed quantities asks for confirmation', async () => {
    const { router } = setup('/products/count?q=papel')
    await screen.findByLabelText('Contado de Papel bond A4')
    await typeInto('Contado de Papel bond A4', '1')
    await userEvent.click(screen.getByRole('link', { name: 'Volver al listado' }))
    await userEvent.click(await screen.findByRole('button', { name: 'Descartar' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/products'))
  })
})
