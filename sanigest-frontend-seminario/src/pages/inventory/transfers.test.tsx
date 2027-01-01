// @vitest-environment jsdom
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { routes } from '@/test/routes'
import { makeStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { apiUrl, ok, permissionsHandler, server } from '@/test/server'
import type { StockLevel, StockTransfer } from '@/types/inventory'
import type { Warehouse } from '@/types/warehouses'
import type { Page } from '@/types/api'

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
async function createBackend(permissions = ALL, single = false) {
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
  const captureRequest = async ({ request }: { request: Request }) => {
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
    http.post(apiUrl('/companies/1/inventory/transfers'), captureRequest),
    http.post(apiUrl('/companies/1/inventory/transfers/*'), captureRequest),
    http.put(apiUrl('/companies/1/inventory/transfers/*'), captureRequest),
    ...handlers,
  )
  const createDraft = (lines: Record<string, string>, from = mainId, to = branchId) => callApi<StockTransfer>('POST', LIST, {
    fromWarehouseId: from, toWarehouseId: to, lines: Object.entries(lines).map(([productId, quantity]) => ({ productId, quantity })),
  })
  const applyAction = (id: string, action: string, body: Json) => callApi<StockTransfer>('POST', `${LIST}/${id}/${action}`, body)
  const stockOf = async (productId = PAPER_ID) => (await callApi<Page<StockLevel>>('GET', `/inventory/levels?productId=${productId}&allProducts=true`))
    .items.map((level) => level.onHand)
  return { sent, mainId, branchId, draft: createDraft, act: applyAction, stock: stockOf }
}

function openScreen(entry: string) {
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return router
}

const mainRegion = () => within(screen.getByRole('main'))
const dialogRegion = () => within(screen.getByRole('dialog'))
const tableRows = (name: string) => within(screen.getByRole('table', { name })).getAllByRole('row').slice(1)
  .map((row) => within(row).getAllByRole('cell').map((td) => td.textContent))
const retypeText = async (input: HTMLElement, text: string) => {
  await userEvent.clear(input)
  await userEvent.type(input, text)
}
const clickButton = async (scope: ReturnType<typeof mainRegion>, name: string) => userEvent.click(await scope.findByRole('button', { name }))

describe('transfers', () => {
  it('sends part of the stock, receives some of it and closes what did not arrive', async () => {
    const { sent, mainId, branchId, stock } = await createBackend()
    const router = openScreen(LIST)
    await userEvent.click(await mainRegion().findByRole('link', { name: '+ Nueva transferencia' }))
    await userEvent.selectOptions(await mainRegion().findByLabelText(/^Almacén que recibe/), BRANCH)
    await userEvent.type(mainRegion().getByLabelText('Buscar producto'), 'papel')
    const paper = await mainRegion().findByLabelText(`Cantidad a enviar de ${PAPER}`)
    expect(paper.closest('tr')?.textContent).toContain('120')
    await userEvent.type(paper, '10')
    await clickButton(mainRegion(), 'Guardar borrador')
    expect(await mainRegion().findByText(/^Borrador guardado/)).toBeTruthy()
    expect(sent[0].body).toEqual({ fromWarehouseId: mainId, toWarehouseId: branchId, lines: [{ productId: PAPER_ID, quantity: '10' }] })
    expect(await stock()).toEqual(['120', '30'])

    await clickButton(mainRegion(), 'Enviar')
    expect(dialogRegion().getByText(/^La mercancía saldrá de/).textContent).toContain(`${MAIN} y quedará en tránsito hasta que ${BRANCH}`)
    await clickButton(dialogRegion(), 'Enviar')
    expect(await mainRegion().findByText(/^Transferencia enviada/)).toBeTruthy()
    expect(sent[1]).toMatchObject({ path: expect.stringMatching(/\/send$/) as string, body: { version: 0 }, key: expect.any(String) as string })
    expect(await stock()).toEqual(['110', '30'])

    await clickButton(mainRegion(), 'Recibir')
    const arrived = dialogRegion().getByLabelText<HTMLInputElement>(`Cantidad que llegó de ${PAPER}`)
    expect(arrived.value).toBe('10')
    await retypeText(arrived, '11')
    await clickButton(dialogRegion(), 'Registrar recepción')
    expect(dialogRegion().getByText('Solo faltan 10 por llegar')).toBeTruthy()
    await retypeText(arrived, '8')
    await clickButton(dialogRegion(), 'Registrar recepción')
    expect(await mainRegion().findByText(/^Recepción registrada. Lo que falta/)).toBeTruthy()
    expect(sent[2].body).toEqual({ version: 1, lines: [{ productId: PAPER_ID, quantity: '8' }] })
    await waitFor(() => expect(tableRows('Productos')[0].slice(2)).toEqual(['10', '8', '2']))
    expect(await stock()).toEqual(['110', '38'])

    await clickButton(mainRegion(), 'Cerrar con faltante')
    expect(dialogRegion().getByText(`2 de ${PAPER}`)).toBeTruthy()
    await clickButton(dialogRegion(), 'Cerrar con faltante')
    expect(dialogRegion().getByText('Explica por qué falta')).toBeTruthy()
    await userEvent.type(dialogRegion().getByLabelText(/^Por qué falta mercancía/), 'Se mojaron')
    await clickButton(dialogRegion(), 'Cerrar con faltante')
    expect(await mainRegion().findByText(/^Transferencia cerrada/)).toBeTruthy()
    expect(sent).toHaveLength(4)
    expect(sent[3].body).toEqual({ version: 2, reason: 'Se mojaron' })
    expect(await mainRegion().findByText('Se mojaron')).toBeTruthy()
    expect(mainRegion().getByText(/^AJU-/)).toBeTruthy()
    expect(await stock()).toEqual(['110', '38'])
    expect(mainRegion().queryByRole('button', { name: /Recibir|Cerrar|Enviar/ })).toBeNull()

    await userEvent.click(mainRegion().getByRole('link', { name: 'Volver al listado' }))
    await waitFor(() => expect(tableRows('Transferencias').map((row) => [row[0], ...row.slice(2)])).toEqual([['TRA-000001', MAIN, BRANCH, '1', 'Recibida']]))
    expect(router.state.location.pathname).toBe(LIST)
  })

  it('"Llegó todo" fills in what is missing, and leaving it blank records nothing', async () => {
    const { draft, act, stock, sent } = await createBackend()
    const { id } = await draft({ [PAPER_ID]: '10', [BINDER_ID]: '4' })
    await act(id, 'send', { version: 0 })
    sent.length = 0
    openScreen(`${LIST}/${id}`)
    await clickButton(mainRegion(), 'Recibir')
    await clickButton(dialogRegion(), 'Dejar en blanco')
    await clickButton(dialogRegion(), 'Registrar recepción')
    expect(dialogRegion().getByText(/al menos un producto que llegó/)).toBeTruthy()
    expect(sent).toHaveLength(0)
    await clickButton(dialogRegion(), 'Llegó todo')
    await clickButton(dialogRegion(), 'Registrar recepción')
    expect(await mainRegion().findByText('Recepción registrada. Ya llegó todo.')).toBeTruthy()
    expect([await stock(), await stock(BINDER_ID)]).toEqual([['110', '40'], ['36', '4']])
  })

  it('the form asks for what is missing, and warns about what is not available without preventing the draft', async () => {
    const { sent, branchId } = await createBackend()
    openScreen(`${LIST}/new?q=papel`)
    const paper = await mainRegion().findByLabelText(`Cantidad a enviar de ${PAPER}`)
    await clickButton(mainRegion(), 'Guardar borrador')
    expect(mainRegion().getByText('Selecciona el almacén que recibe')).toBeTruthy()
    expect(mainRegion().getByText('Escribe la cantidad de al menos un producto.')).toBeTruthy()
    await userEvent.selectOptions(mainRegion().getByLabelText(/^Almacén que recibe/), BRANCH)
    await userEvent.type(paper, '0')
    expect(mainRegion().getByText('Escribe una cantidad mayor que cero')).toBeTruthy()
    await clickButton(mainRegion(), 'Guardar borrador')
    expect(sent).toHaveLength(0)
    await retypeText(paper, '121')
    expect(mainRegion().getByText('Ahora solo hay 120 disponibles')).toBeTruthy()
    await clickButton(mainRegion(), 'Guardar borrador')
    await mainRegion().findByText(/^Borrador guardado/)
    // On sending it, the product says why not.
    await clickButton(mainRegion(), 'Enviar')
    await clickButton(dialogRegion(), 'Enviar')
    expect(await mainRegion().findByText('Solo hay 120 disponibles en el almacén de origen')).toBeTruthy()
    expect(mainRegion().getByText('No se registró nada. Revisa los productos marcados.')).toBeTruthy()
    expect(mainRegion().getByRole('button', { name: 'Enviar' })).toBeTruthy()
    expect(sent[0].body.toWarehouseId).toBe(branchId)
  })

  it('the source is not offered as the receiving warehouse, and choosing it as the source empties the other', async () => {
    await createBackend()
    openScreen(`${LIST}/new`)
    const receiving = await mainRegion().findByLabelText<HTMLSelectElement>(/^Almacén que recibe/)
    const offered = () => [...receiving.options].map((option) => option.text)
    expect(offered()).toEqual(['Selecciona un almacén', BRANCH])
    await userEvent.selectOptions(receiving, BRANCH)
    await userEvent.selectOptions(mainRegion().getByLabelText(/^Almacén de donde sale/), BRANCH)
    expect(receiving.value).toBe('')
    expect(offered()).toEqual(['Selecciona un almacén', MAIN])
  })

  it('edits a draft from another source and cancels it', async () => {
    const { draft, sent, mainId, branchId, stock } = await createBackend()
    const { id } = await draft({ [PAPER_ID]: '10' })
    sent.length = 0
    const router = openScreen(`${LIST}/${id}/edit?q=papel`)
    expect((await mainRegion().findByLabelText<HTMLInputElement>(`Cantidad a enviar de ${PAPER}`)).value).toBe('10')
    await userEvent.selectOptions(mainRegion().getByLabelText(/^Almacén de donde sale/), BRANCH)
    await userEvent.selectOptions(mainRegion().getByLabelText(/^Almacén que recibe/), MAIN)
    await waitFor(() => expect(mainRegion().getByLabelText(`Cantidad a enviar de ${PAPER}`).closest('tr')?.textContent).toContain('30'))
    await userEvent.type(mainRegion().getByLabelText('Observaciones'), 'Devolver')
    await clickButton(mainRegion(), 'Guardar borrador')
    await mainRegion().findByText(/^Borrador guardado/)
    expect(sent[0]).toMatchObject({
      path: `/${id}`, body: { version: 0, fromWarehouseId: branchId, toWarehouseId: mainId, notes: 'Devolver', lines: [{ productId: PAPER_ID, quantity: '10' }] },
    })
    await clickButton(mainRegion(), 'Cancelar transferencia')
    await clickButton(dialogRegion(), 'Cancelar transferencia')
    expect(await mainRegion().findByText('Transferencia cancelada.')).toBeTruthy()
    expect(await stock()).toEqual(['120', '30'])
    // It is no longer a draft: its edit leads to its page.
    await router.navigate(`${LIST}/${id}/edit`)
    await waitFor(() => expect(router.state.location.pathname).toBe(`${LIST}/${id}`))
  })

  it('if someone else changed it, it says so and shows how it is now', async () => {
    const { draft, act } = await createBackend()
    const { id } = await draft({ [PAPER_ID]: '10' })
    openScreen(`${LIST}/${id}`)
    await clickButton(mainRegion(), 'Enviar')
    await act(id, 'send', { version: 0 })
    await clickButton(dialogRegion(), 'Enviar')
    expect(await dialogRegion().findByText(/^Otra persona cambió esta transferencia/)).toBeTruthy()
    await clickButton(dialogRegion(), 'Volver')
    expect(await mainRegion().findByRole('button', { name: 'Recibir' })).toBeTruthy()
  })

  it('the product shows what is in transit, and its history leads to the transfer', async () => {
    const { draft, act } = await createBackend()
    const { id } = await draft({ [PAPER_ID]: '10' })
    await act(id, 'send', { version: 0 })
    openScreen(`/products/${PAPER_ID}?tab=inventory`)
    expect((await mainRegion().findByText('En tránsito entre almacenes')).nextElementSibling?.textContent).toBe('10')
    await clickButton(mainRegion(), 'Movimientos')
    expect((await mainRegion().findByRole('link', { name: 'TRA-000001' })).getAttribute('href')).toBe(`${LIST}/${id}`)
    cleanup()
    openScreen(`/products/${BINDER_ID}?tab=inventory`)
    await mainRegion().findByRole('table', { name: 'Existencias por almacén' })
    expect(mainRegion().queryByText('En tránsito entre almacenes')).toBeNull()
  })

  it('whoever only reads sees them but moves nothing, and with a single warehouse it explains why', async () => {
    const { draft } = await createBackend(READ)
    const { id } = await draft({ [PAPER_ID]: '10' })
    openScreen(LIST)
    await mainRegion().findByRole('link', { name: 'TRA-000001' })
    expect(mainRegion().queryByRole('link', { name: '+ Nueva transferencia' })).toBeNull()
    cleanup()
    openScreen(`${LIST}/${id}`)
    await mainRegion().findByRole('heading', { name: 'TRA-000001' })
    expect(mainRegion().queryByRole('button', { name: /Enviar|Cancelar/ })).toBeNull()
    cleanup()
    openScreen(`${LIST}/new`)
    expect(await screen.findByText(/no tienes acceso|sin acceso/i)).toBeTruthy()
    cleanup()
    resetProductsMock()
    await createBackend(ALL, true)
    openScreen(`${LIST}/new`)
    expect(await mainRegion().findByText(/necesitas al menos dos almacenes/)).toBeTruthy()
    expect(mainRegion().queryByRole('button', { name: 'Guardar borrador' })).toBeNull()
  })

  it.each(['RECEIVED', 'DRAFT'])('filters by state: %s', async (status) => {
    const { draft } = await createBackend()
    await draft({ [PAPER_ID]: '10' })
    openScreen(`${LIST}?status=${status}`)
    if (status === 'DRAFT') expect(await mainRegion().findByRole('link', { name: 'TRA-000001' })).toBeTruthy()
    else expect(await mainRegion().findByText(/nada|no hay resultados|no encontramos/i)).toBeTruthy()
  })
})
