// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import type { KardexEntry } from '@/types/inventory'

/** The Kardex tab, the correction of value and the list of what has no cost, on the real routes. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => {
  vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true')
  vi.stubEnv('VITE_FEATURE_INVOICES', 'true')
})
afterEach(() => {
  cleanup()
  server.resetHandlers()
  resetProductsMock()
  vi.unstubAllEnvs()
  vi.restoreAllMocks()
})
afterAll(() => server.close())

const ALL = ['PRODUCTS_READ', 'PRODUCTS_COST_READ', 'INVENTORY_READ', 'INVENTORY_MANAGE', 'REPORTS_EXPORT', 'INVOICES_READ', 'COMPANY_READ']
const PAPER = '/products/00000000-0000-4000-a000-000100000003'
const WAREHOUSE = '0b7f3a52-8c1d-4c55-9e0a-7d5f1c2b3a49'
const KARDEX = apiUrl(`/companies/1${PAPER}/kardex`)

function setup(entry: string, permissions = ALL) {
  const requests: Request[] = []
  server.events.removeAllListeners()
  server.events.on('request:start', ({ request }) => { requests.push(request.clone()) })
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    ...createProductsHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  render(<Provider store={store}><RouterProvider router={createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })} /></Provider>)
  return { sentTo: (path: string) => requests.filter((request) => new URL(request.url).pathname.endsWith(path)) }
}

const createEntry = (values: Partial<KardexEntry>): KardexEntry => ({
  id: '1', date: '2026-03-02', kind: 'SALE', documentId: 'f1', documentNumber: 'FAC-000001', partId: null, partNumber: null, warehouseId: WAREHOUSE,
  quantity: '-1', missing: null, unitCost: '33.333333', value: '-33.33', costDifference: null, balance: { quantity: '2', value: '66.67' }, notes: null, ...values,
})
const serveKardex = (items: KardexEntry[], hidden = false) => server.use(http.get(KARDEX, () => ok({
  items, page: 0, size: 20, totalElements: items.length, totalPages: 1,
  opening: { quantity: '3', value: hidden ? null : '100.00' }, closing: { quantity: '2', value: hidden ? null : '66.67' },
})))
const findTable = () => screen.findByRole('table', { name: 'Kardex' })
const headerTexts = (element: HTMLElement) => within(element).getAllByRole('columnheader').map((th) => th.textContent)
const cellTexts = (element: HTMLElement) => within(element).getAllByRole('row').slice(1).map((row) => within(row).getAllByRole('cell').map((td) => td.textContent))
const getButton = (name: string) => screen.getByRole<HTMLButtonElement>('button', { name })

it('shows what came in and went out, with its cost and its balance', async () => {
  setup(`${PAPER}?tab=kardex`)
  serveKardex([
    createEntry({ id: '1' }),
    createEntry({ id: '2', kind: 'PURCHASE', documentId: 'c1', documentNumber: 'CMP-000001', partNumber: 'RCP-000001', quantity: '1000', value: '40000.00', unitCost: '40.00', costDifference: '-5.00', balance: { quantity: '1002', value: '40066.67' } }),
  ])
  await screen.findByRole('cell', { name: 'Venta facturada' })
  expect(headerTexts(await findTable())).toEqual(
    ['Fecha', 'Movimiento', 'Documento', 'Entrada', 'Salida', 'Existencias', 'Costo unitario', 'Valor', 'Valor total'])
  expect(cellTexts(await findTable())).toEqual([
    ['02/03/2026', 'Venta facturada', 'FAC-000001', '—', '1', '2', 'RD$ 33.33', 'RD$ -33.33', 'RD$ 66.67'],
    ['02/03/2026', 'Compra recibida · RCP-000001 Diferencia de costo: RD$ -5.00', 'CMP-000001', '1,000', '—', '1,002', 'RD$ 40.00', 'RD$ 40,000.00', 'RD$ 40,066.67'],
  ])
  expect(screen.getByRole('link', { name: 'FAC-000001' }).getAttribute('href')).toBe('/invoices/f1')
  for (const [label, value] of [['Existencia anterior', '3'], ['Existencia final', '2'], ['Valor anterior', 'RD$ 100.00'], ['Valor final', 'RD$ 66.67']]) {
    expect(screen.getByText(label).nextElementSibling?.textContent).toBe(value)
  }
})

it('whoever cannot see costs, export or manage only sees units', async () => {
  setup(`${PAPER}?tab=kardex`, ['PRODUCTS_READ', 'INVENTORY_READ', 'COMPANY_READ'])
  serveKardex([createEntry({ unitCost: null, value: null, balance: { quantity: '2', value: null } })], true)
  await screen.findByRole('cell', { name: 'Venta facturada' })
  expect(headerTexts(await findTable())).toEqual(['Fecha', 'Movimiento', 'Documento', 'Entrada', 'Salida', 'Existencias'])
  expect(screen.queryByText('Valor final')).toBeNull()
  for (const name of ['Exportar CSV', 'Corregir valor']) expect(screen.queryByRole('button', { name })).toBeNull()
  expect(screen.queryByText(/RD\$/)).toBeNull()
})

it('filters by date and movement, and exports the same filter', async () => {
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: () => 'blob:x', revokeObjectURL: () => undefined }))
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)
  const { sentTo } = setup(`${PAPER}?tab=kardex`)
  await screen.findByRole('cell', { name: 'Existencia inicial' })
  await userEvent.selectOptions(screen.getByLabelText('Movimiento'), 'INITIAL')
  await userEvent.type(screen.getByLabelText('Desde'), '2020-01-01')
  await screen.findByRole('cell', { name: 'Existencia inicial' })
  await waitFor(() => expect(getButton('Exportar CSV').disabled).toBe(false))
  await userEvent.click(getButton('Exportar CSV'))
  await waitFor(() => expect(sentTo('/kardex/export')).toHaveLength(1))
  const query = Object.fromEntries(new URL(sentTo('/kardex/export')[0].url).searchParams)
  expect(query).toEqual({ kind: 'INITIAL', from: '2020-01-01', language: 'es-DO' })
  expect(Object.fromEntries(new URL(sentTo('/kardex').at(-1)!.url).searchParams)).toEqual({ kind: 'INITIAL', from: '2020-01-01', size: '20' })

  const before = sentTo('/kardex').length
  await userEvent.type(screen.getByLabelText('Hasta'), '2019-01-01')
  expect(await screen.findByText(/debe ser anterior|no puede ser posterior|anterior o igual/i)).toBeTruthy()
  expect(sentTo('/kardex')).toHaveLength(before)
})

it('corrects the value with a reason, once', async () => {
  const { sentTo } = setup(`${PAPER}?tab=kardex`)
  await screen.findByRole('cell', { name: 'Existencia inicial' })
  await userEvent.click(getButton('Corregir valor'))
  const dialog = within(screen.getByRole('dialog', { name: 'Corregir valor' }))
  expect(dialog.getByText(/^Hay/).textContent).toBe('Hay 120 de Papel bond A4 con un valor de RD$ 30,000.00.')
  await userEvent.click(dialog.getByRole('button', { name: 'Guardar corrección' }))
  await dialog.findByText('Escribe el costo de cada unidad')
  expect(dialog.getByText('Explica el motivo de la corrección')).toBeTruthy()
  expect(sentTo('/inventory/revaluations')).toHaveLength(0)

  await userEvent.type(dialog.getByLabelText(/^Nuevo costo unitario/), '250')
  await userEvent.type(dialog.getByLabelText(/^Motivo/), 'Costo mal escrito')
  await userEvent.click(dialog.getByRole('button', { name: 'Guardar corrección' }))
  await dialog.findByText('Las existencias ya valen eso')

  // The connection drops: the same data goes again with the same key.
  server.use(http.post(apiUrl('/companies/1/inventory/revaluations'), () => new HttpResponse(null, { status: 504 }), { once: true }))
  await userEvent.clear(dialog.getByLabelText(/^Nuevo costo unitario/))
  await userEvent.type(dialog.getByLabelText(/^Nuevo costo unitario/), '260')
  await userEvent.click(dialog.getByRole('button', { name: 'Guardar corrección' }))
  await dialog.findByText(/^No sabemos si la corrección se registró/)
  await userEvent.click(dialog.getByRole('button', { name: 'Guardar corrección' }))

  await screen.findByText('Corrección de valor REV-000001 registrada')
  const sent = sentTo('/inventory/revaluations')
  const keys = sent.map((request) => request.headers.get('Idempotency-Key'))
  expect(keys[1]).toBe(keys[2])
  expect(keys[0]).not.toBe(keys[1])
  expect(await sent[2].json()).toEqual({ productId: PAPER.slice('/products/'.length), unitCost: '260.00', reason: 'Costo mal escrito' })
  const row = (await screen.findByRole('cell', { name: /^Valoración de las existencias/ })).closest('tr') as HTMLElement
  expect(within(row).getAllByRole('cell').slice(1).map((td) => td.textContent)).toEqual(
    ['Valoración de las existencias — Costo mal escrito', 'REV-000001', '—', '—', '120', 'RD$ 260.00', 'RD$ 1,200.00', 'RD$ 31,200.00'])
})

it('lists the stock without a cost, only for whoever can see the costs', async () => {
  const { sentTo } = setup('/products')
  await screen.findByRole('table')
  await userEvent.selectOptions(screen.getByLabelText('Costo'), 'true')
  await waitFor(() => expect(new URL(sentTo('/companies/1/products').at(-1)!.url).searchParams.get('withoutCost')).toBe('true'))
  cleanup()
  const hidden = setup('/products?withoutCost=true', ['PRODUCTS_READ', 'COMPANY_READ'])
  await screen.findByRole('table')
  expect(screen.queryByLabelText('Costo')).toBeNull()
  expect(new URL(hidden.sentTo('/companies/1/products').at(-1)!.url).searchParams.has('withoutCost')).toBe(false)
})
