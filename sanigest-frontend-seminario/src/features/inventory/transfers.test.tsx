// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/shared/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import type { StockLevel } from './api/inventoryApi'
import type { Warehouse } from '@/features/warehouses/api/warehousesApi'
import type { StockTransfer } from './api/transfersApi'
import type { Page } from '@/shared/api'

/** Transfers between warehouses on the real routes, against the simulated backend. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => { vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true') })
afterEach(() => {
  cleanup()
  server.resetHandlers()
  resetProductsMock()
  localStorage.clear()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const READ = ['PRODUCTS_READ', 'INVENTORY_READ', 'COMPANY_READ']
const ALL = [...READ, 'INVENTORY_MANAGE']
/** Papel bond A4: 120 in total. */
const PAPER_ID = '00000000-0000-4000-a000-000100000003'
const PAPER = 'Papel bond A4'
/** Archivador esencial: 40 in total. */
const BINDER_ID = '00000000-0000-4000-a000-000100000006'
const MAIN = 'Almacén principal'
const BRANCH = 'Sucursal Naco'
const LIST = '/inventory/transfers'

type Json = Record<string, unknown>

async function callApi<T>(method: string, path: string, body?: Json): Promise<T> {
  const response = await fetch(apiUrl(`/companies/1${path}`), {
    method, headers: { Authorization: 'Bearer otro', 'Content-Type': 'application/json', 'Idempotency-Key': crypto.randomUUID() },
    ...(body && { body: JSON.stringify(body) }),
  })
  expect(response.ok).toBe(true)
  return (await response.json() as { data: T }).data
}

/** The backend, with a branch that already has 30 of paper unless `single`. */
async function backend(permissions = ALL, single = false) {
  const handlers = createProductsHandlers({ latencyMs: 0 })
  server.use(...handlers)
  const sent: { path: string; body: Json; key: string | null }[] = []
  let branchId = ''
  if (!single) {
    branchId = (await callApi<Warehouse>('POST', '/warehouses', { code: 'ALM-02', name: BRANCH })).id
    await callApi('POST', '/products/stock-adjustments', {
      reason: 'COUNT', notes: null, warehouseId: branchId, lines: [{ productId: PAPER_ID, expectedStock: '0', countedStock: '30' }],
    })
  }
  const mainId = (await callApi<Warehouse[]>('GET', '/warehouses'))[0].id
  const capture = async ({ request }: { request: Request }) => {
    sent.push({
      path: new URL(request.url).pathname.replace(/^.*\/transfers/, ''), body: await request.clone().json() as Json,
      key: request.headers.get('Idempotency-Key'),
    })
  }
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.post(apiUrl('/companies/1/inventory/transfers'), capture),
    http.post(apiUrl('/companies/1/inventory/transfers/*'), capture),
    http.put(apiUrl('/companies/1/inventory/transfers/*'), capture),
    ...handlers,
  )
  const draft = (lines: Record<string, string>, from = mainId, to = branchId) => callApi<StockTransfer>('POST', LIST, {
    fromWarehouseId: from, toWarehouseId: to, lines: Object.entries(lines).map(([productId, quantity]) => ({ productId, quantity })),
  })
  const act = (id: string, action: string, body: Json) => callApi<StockTransfer>('POST', `${LIST}/${id}/${action}`, body)
  const stock = async (productId = PAPER_ID) => (await callApi<Page<StockLevel>>('GET', `/inventory/levels?productId=${productId}&allProducts=true`))
    .items.map((l) => l.onHand)
  return { sent, mainId, branchId, draft, act, stock }
}

function open(entry: string) {
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return router
}

const main = () => within(screen.getByRole('main'))
const dialog = () => within(screen.getByRole('dialog'))
const rows = (name: string) => within(screen.getByRole('table', { name })).getAllByRole('row').slice(1)
  .map((row) => within(row).getAllByRole('cell').map((td) => td.textContent))
const retype = async (input: HTMLElement, text: string) => {
  await userEvent.clear(input)
  await userEvent.type(input, text)
}
const click = async (scope: ReturnType<typeof main>, name: string) => userEvent.click(await scope.findByRole('button', { name }))

describe('transfers', () => {
  it('sends part of the stock, receives some of it and closes what did not arrive', async () => {
    const { sent, mainId, branchId, stock } = await backend()
    const router = open(LIST)
    await userEvent.click(await main().findByRole('link', { name: '+ Nueva transferencia' }))
    await userEvent.selectOptions(await main().findByLabelText(/^Almacén que recibe/), BRANCH)
    const paper = await main().findByLabelText(`Cantidad a enviar de ${PAPER}`)
    expect(paper.closest('tr')?.textContent).toContain('120')
    await userEvent.type(paper, '10')
    await click(main(), 'Guardar borrador')
    expect(await main().findByText(/^Borrador guardado/)).toBeTruthy()
    expect(sent[0].body).toEqual({ fromWarehouseId: mainId, toWarehouseId: branchId, lines: [{ productId: PAPER_ID, quantity: '10' }] })
    expect(await stock()).toEqual(['120', '30'])

    await click(main(), 'Enviar')
    expect(dialog().getByText(/^La mercancía saldrá de/).textContent).toContain(`${MAIN} y quedará en tránsito hasta que ${BRANCH}`)
    await click(dialog(), 'Enviar')
    expect(await main().findByText(/^Transferencia enviada/)).toBeTruthy()
    expect(sent[1]).toMatchObject({ path: expect.stringMatching(/\/send$/) as string, body: { version: 0 }, key: expect.any(String) as string })
    expect(await stock()).toEqual(['110', '30'])

    await click(main(), 'Recibir')
    const arrived = dialog().getByLabelText<HTMLInputElement>(`Cantidad que llegó de ${PAPER}`)
    expect(arrived.value).toBe('10')
    await retype(arrived, '11')
    await click(dialog(), 'Registrar recepción')
    expect(dialog().getByText('Solo faltan 10 por llegar')).toBeTruthy()
    await retype(arrived, '8')
    await click(dialog(), 'Registrar recepción')
    expect(await main().findByText(/^Recepción registrada. Lo que falta/)).toBeTruthy()
    expect(sent[2].body).toEqual({ version: 1, lines: [{ productId: PAPER_ID, quantity: '8' }] })
    await waitFor(() => expect(rows('Productos')[0].slice(2)).toEqual(['10', '8', '2']))
    expect(await stock()).toEqual(['110', '38'])

    await click(main(), 'Cerrar con faltante')
    expect(dialog().getByText(`2 de ${PAPER}`)).toBeTruthy()
    await click(dialog(), 'Cerrar con faltante')
    expect(dialog().getByText('Explica por qué falta')).toBeTruthy()
    await userEvent.type(dialog().getByLabelText(/^Por qué falta mercancía/), 'Se mojaron')
    await click(dialog(), 'Cerrar con faltante')
    expect(await main().findByText(/^Transferencia cerrada/)).toBeTruthy()
    expect(sent).toHaveLength(4)
    expect(sent[3].body).toEqual({ version: 2, reason: 'Se mojaron' })
    expect(await main().findByText('Se mojaron')).toBeTruthy()
    expect(main().getByText(/^AJU-/)).toBeTruthy()
    expect(await stock()).toEqual(['110', '38'])
    expect(main().queryByRole('button', { name: /Recibir|Cerrar|Enviar/ })).toBeNull()

    await userEvent.click(main().getByRole('link', { name: 'Volver al listado' }))
    await waitFor(() => expect(rows('Transferencias').map((r) => [r[0], ...r.slice(2)])).toEqual([['TRA-000001', MAIN, BRANCH, '1', 'Recibida']]))
    expect(router.state.location.pathname).toBe(LIST)
  })

  it('"Llegó todo" fills in what is missing, and leaving it blank records nothing', async () => {
    const { draft, act, stock, sent } = await backend()
    const { id } = await draft({ [PAPER_ID]: '10', [BINDER_ID]: '4' })
    await act(id, 'send', { version: 0 })
    sent.length = 0
    open(`${LIST}/${id}`)
    await click(main(), 'Recibir')
    await click(dialog(), 'Dejar en blanco')
    await click(dialog(), 'Registrar recepción')
    expect(dialog().getByText(/al menos un producto que llegó/)).toBeTruthy()
    expect(sent).toHaveLength(0)
    await click(dialog(), 'Llegó todo')
    await click(dialog(), 'Registrar recepción')
    expect(await main().findByText('Recepción registrada. Ya llegó todo.')).toBeTruthy()
    expect([await stock(), await stock(BINDER_ID)]).toEqual([['110', '40'], ['36', '4']])
  })

  it('the form asks for what is missing, and warns about what is not available without preventing the draft', async () => {
    const { sent, branchId } = await backend()
    open(`${LIST}/new`)
    const paper = await main().findByLabelText(`Cantidad a enviar de ${PAPER}`)
    await click(main(), 'Guardar borrador')
    expect(main().getByText('Selecciona el almacén que recibe')).toBeTruthy()
    expect(main().getByText('Escribe la cantidad de al menos un producto.')).toBeTruthy()
    await userEvent.selectOptions(main().getByLabelText(/^Almacén que recibe/), MAIN)
    expect(main().getByText('Elige un almacén distinto del de origen')).toBeTruthy()
    await userEvent.selectOptions(main().getByLabelText(/^Almacén que recibe/), BRANCH)
    await userEvent.type(paper, '0')
    expect(main().getByText('Escribe una cantidad mayor que cero')).toBeTruthy()
    await click(main(), 'Guardar borrador')
    expect(sent).toHaveLength(0)
    await retype(paper, '121')
    expect(main().getByText('Ahora solo hay 120 disponibles')).toBeTruthy()
    await click(main(), 'Guardar borrador')
    await main().findByText(/^Borrador guardado/)
    // On sending it, the product says why not.
    await click(main(), 'Enviar')
    await click(dialog(), 'Enviar')
    expect(await main().findByText('Solo hay 120 disponibles en el almacén de origen')).toBeTruthy()
    expect(main().getByText('No se registró nada. Revisa los productos marcados.')).toBeTruthy()
    expect(main().getByRole('button', { name: 'Enviar' })).toBeTruthy()
    expect(sent[0].body.toWarehouseId).toBe(branchId)
  })

  it('edits a draft from another source and cancels it', async () => {
    const { draft, sent, mainId, branchId, stock } = await backend()
    const { id } = await draft({ [PAPER_ID]: '10' })
    sent.length = 0
    const router = open(`${LIST}/${id}/edit`)
    expect((await main().findByLabelText<HTMLInputElement>(`Cantidad a enviar de ${PAPER}`)).value).toBe('10')
    await userEvent.selectOptions(main().getByLabelText(/^Almacén de donde sale/), BRANCH)
    await userEvent.selectOptions(main().getByLabelText(/^Almacén que recibe/), MAIN)
    await waitFor(() => expect(main().getByLabelText(`Cantidad a enviar de ${PAPER}`).closest('tr')?.textContent).toContain('30'))
    await userEvent.type(main().getByLabelText('Observaciones'), 'Devolver')
    await click(main(), 'Guardar borrador')
    await main().findByText(/^Borrador guardado/)
    expect(sent[0]).toMatchObject({
      path: `/${id}`, body: { version: 0, fromWarehouseId: branchId, toWarehouseId: mainId, notes: 'Devolver', lines: [{ productId: PAPER_ID, quantity: '10' }] },
    })
    await click(main(), 'Cancelar transferencia')
    await click(dialog(), 'Cancelar transferencia')
    expect(await main().findByText('Transferencia cancelada.')).toBeTruthy()
    expect(await stock()).toEqual(['120', '30'])
    // It is no longer a draft: its edit leads to its page.
    await router.navigate(`${LIST}/${id}/edit`)
    await waitFor(() => expect(router.state.location.pathname).toBe(`${LIST}/${id}`))
  })

  it('if someone else changed it, it says so and shows how it is now', async () => {
    const { draft, act } = await backend()
    const { id } = await draft({ [PAPER_ID]: '10' })
    open(`${LIST}/${id}`)
    await click(main(), 'Enviar')
    await act(id, 'send', { version: 0 })
    await click(dialog(), 'Enviar')
    expect(await dialog().findByText(/^Otra persona cambió esta transferencia/)).toBeTruthy()
    await click(dialog(), 'Volver')
    expect(await main().findByRole('button', { name: 'Recibir' })).toBeTruthy()
  })

  it('the product shows what is in transit, and its history leads to the transfer', async () => {
    const { draft, act } = await backend()
    const { id } = await draft({ [PAPER_ID]: '10' })
    await act(id, 'send', { version: 0 })
    open(`/products/${PAPER_ID}?tab=inventory`)
    expect((await main().findByText('En tránsito entre almacenes')).nextElementSibling?.textContent).toBe('10')
    await click(main(), 'Historial')
    expect((await main().findByRole('link', { name: 'TRA-000001' })).getAttribute('href')).toBe(`${LIST}/${id}`)
    cleanup()
    open(`/products/${BINDER_ID}?tab=inventory`)
    await main().findByRole('table', { name: 'Existencias por almacén' })
    expect(main().queryByText('En tránsito entre almacenes')).toBeNull()
  })

  it('whoever only reads sees them but moves nothing, and with a single warehouse it explains why', async () => {
    const { draft } = await backend(READ)
    const { id } = await draft({ [PAPER_ID]: '10' })
    open(LIST)
    await main().findByRole('link', { name: 'TRA-000001' })
    expect(main().queryByRole('link', { name: '+ Nueva transferencia' })).toBeNull()
    cleanup()
    open(`${LIST}/${id}`)
    await main().findByRole('heading', { name: 'TRA-000001' })
    expect(main().queryByRole('button', { name: /Enviar|Cancelar/ })).toBeNull()
    cleanup()
    open(`${LIST}/new`)
    expect(await screen.findByText(/no tienes acceso|sin acceso/i)).toBeTruthy()
    cleanup()
    resetProductsMock()
    await backend(ALL, true)
    open(`${LIST}/new`)
    expect(await main().findByText(/necesitas al menos dos almacenes/)).toBeTruthy()
    expect(main().queryByRole('button', { name: 'Guardar borrador' })).toBeNull()
  })

  it.each(['RECEIVED', 'DRAFT'])('filters by state: %s', async (status) => {
    const { draft } = await backend()
    await draft({ [PAPER_ID]: '10' })
    open(`${LIST}?status=${status}`)
    if (status === 'DRAFT') expect(await main().findByRole('link', { name: 'TRA-000001' })).toBeTruthy()
    else expect(await main().findByText(/nada|no hay resultados|no encontramos/i)).toBeTruthy()
  })
})
