// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { tokenReceived } from '@/store/slices/authSlice'
import { makeStore } from '@/store/store'
import { routes } from '@/test/routes'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true'))
afterEach(() => {
  server.resetHandlers()
  resetProductsMock()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const ALL = ['PRODUCTS_READ', 'PRODUCTS_COST_READ', 'PRODUCTS_CREATE', 'PRODUCTS_UPDATE', 'INVENTORY_READ']
const productPath = (index: number) => `/products/00000000-0000-4000-a000-0001${String(index).padStart(8, '0')}`
const SERVICE = productPath(0)
/** It has 120 in stock. */
const PAPER = productPath(3)
/** Without units or movements. */
const LAPTOP = productPath(5)

function setup(entry: string, permissions = ALL) {
  const writes: Record<string, unknown>[] = []
  server.use(
    permissionsHandler({ 1: permissions }),
    http.get(apiUrl('/users/me'), () => ok({ id: 'u1', firstName: 'Ana', lastName: 'Pérez', email: 'ana@example.com' })),
    http.get(apiUrl('/users/me/companies'), () => ok([
      { companyId: 1, companyName: 'Empresa 1', membershipId: 'm-1', role: 'ADMIN', membershipStatus: 'ACTIVE', joinedAt: '2026-01-10T14:00:00Z' },
    ])),
    http.post(apiUrl('/companies/1/products/:id/variants'), async ({ request }) => { writes.push(await request.clone().json() as Record<string, unknown>) }),
    http.put(apiUrl('/companies/1/products/:id'), async ({ request }) => { writes.push(await request.clone().json() as Record<string, unknown>) }),
    ...createProductsHandlers({ latencyMs: 0 }),
  )
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter(routes[0].children ?? [], { initialEntries: [entry] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { router, writes }
}

const field = (label: RegExp | string) => screen.getByLabelText<HTMLInputElement>(label)
const button = (name: string | RegExp) => screen.getByRole<HTMLButtonElement>('button', { name })

/** Three sizes and two colors, on the form of the laptop. */
async function typeSizesAndColors() {
  await userEvent.type(await screen.findByLabelText(/^Característica 1/), 'Talla')
  await userEvent.type(field(/^Valores de la característica 1/), 'S, M, L')
  await userEvent.click(button('+ Otra característica'))
  await userEvent.type(field(/^Característica 2/), 'Color')
  await userEvent.type(field(/^Valores de la característica 2/), 'Rojo, Azul')
}

async function createEveryVariant() {
  const view = setup(`${LAPTOP}/variants/new`)
  await typeSizesAndColors()
  await userEvent.click(button('Crear 6 variantes'))
  await screen.findByRole('link', { name: 'Computadora portátil - M / Rojo' })
  return view
}

describe('variants of an item', () => {
  it('creates the chosen combinations, with what was left empty taken from the item', async () => {
    const { router, writes } = setup(LAPTOP)
    await userEvent.click(await screen.findByRole('link', { name: 'Crear variantes' }))
    await typeSizesAndColors()
    expect(field('Precio sin ITBIS de M / Rojo').placeholder).toBe('42,000.00')
    await userEvent.click(field('L / Azul'))
    await userEvent.type(field('SKU de S / Rojo'), 'LAP-SR')
    await userEvent.type(field('Precio sin ITBIS de S / Rojo'), '45000')
    await userEvent.type(field('Existencia inicial de S / Rojo'), '4')
    await userEvent.click(button('Crear 5 variantes'))

    // The form has a table with the same name: only after leaving it is this the one of the record.
    await waitFor(() => expect(router.state.location.pathname).toBe(LAPTOP))
    await waitFor(() => expect(within(screen.getByRole('table', { name: 'Variantes' })).getAllByRole('row')).toHaveLength(6))
    expect(router.state.location.search).toBe('?tab=variants')
    expect(screen.getByText('Cambios guardados')).toBeTruthy()
    expect(writes[0]).toEqual({
      version: 0, trackInventory: true, tracking: 'NONE', minStock: '2',
      attributes: [{ name: 'Talla', values: ['S', 'M', 'L'] }, { name: 'Color', values: ['Rojo', 'Azul'] }],
      variants: [
        { values: ['S', 'Rojo'], sku: 'LAP-SR', price: '45000.00', initialStock: '4' }, { values: ['S', 'Azul'] }, { values: ['M', 'Rojo'] },
        { values: ['M', 'Azul'] }, { values: ['L', 'Rojo'] },
      ],
    })
    for (const tab of ['Inventario', 'Movimientos', 'Kardex']) expect(screen.queryByRole('button', { name: tab })).toBeNull()
  })

  it('points at what is missing and at what the server rejects, without losing what was typed', async () => {
    const { writes } = setup(`${LAPTOP}/variants/new`)
    await screen.findByLabelText(/^Característica 1/)
    expect(screen.getByText('Escribe las características y sus valores para ver las combinaciones.')).toBeTruthy()
    await userEvent.click(button('Crear 0 variantes'))
    expect(field(/^Característica 1/).getAttribute('aria-invalid')).toBe('true')
    expect(writes).toEqual([])

    await userEvent.type(field(/^Característica 1/), 'Talla')
    await userEvent.type(field(/^Valores de la característica 1/), 'S, M')
    await userEvent.type(field('SKU de M'), 'PRO-004')
    await userEvent.click(button('Crear 2 variantes'))
    expect(await screen.findByText('Ya existe un artículo con ese SKU')).toBeTruthy()
    expect(field('SKU de M').getAttribute('aria-invalid')).toBe('true')
    await userEvent.clear(field('SKU de M'))
    expect(screen.queryByText('Ya existe un artículo con ese SKU')).toBeNull()
  })

  it('explains why an item with stock movements cannot have them', async () => {
    setup(`${PAPER}/variants/new`)
    await userEvent.type(await screen.findByLabelText(/^Característica 1/), 'Tamaño')
    await userEvent.type(field(/^Valores de la característica 1/), 'Carta')
    await userEvent.click(button('Crear 1 variante'))
    expect(await screen.findByText(/^Ya tiene movimientos de existencias o documentos/)).toBeTruthy()
  })

  it('a version conflict asks to reload', async () => {
    setup(`${LAPTOP}/variants/new`)
    server.use(http.post(apiUrl('/companies/1/products/:id/variants'), () => fail(409)))
    await userEvent.type(await screen.findByLabelText(/^Característica 1/), 'Talla')
    await userEvent.type(field(/^Valores de la característica 1/), 'S')
    await userEvent.click(button('Crear 1 variante'))
    expect(await screen.findByText(/^Alguien cambió este artículo/)).toBeTruthy()
  })

  it('later only offers the combinations that are missing', async () => {
    await createEveryVariant()
    await userEvent.click(screen.getByRole('link', { name: '+ Añadir variantes' }))
    const sizes = await screen.findByLabelText('Más valores de Talla')
    expect(screen.queryByRole('button', { name: '+ Otra característica' })).toBeNull()
    await userEvent.type(sizes, 'XL')
    expect(screen.getAllByRole('checkbox', { name: / \/ / }).map((box) => box.closest('label')?.textContent)).toEqual(['XL / Rojo', 'XL / Azul'])
    await userEvent.click(button('Crear 2 variantes'))
    expect(await screen.findByRole('link', { name: 'Computadora portátil - XL / Azul' })).toBeTruthy()
  })

  it('the list shows the parent with its count, and the SKU of a variant finds it', async () => {
    const { router } = await createEveryVariant()
    await router.navigate('/products?q=portatil')
    const row = (await screen.findByRole('link', { name: 'Computadora portátil' })).closest('tr') as HTMLElement
    expect(within(row).getByText('6 variantes')).toBeTruthy()
    expect(screen.getAllByRole('row')).toHaveLength(2)
    await router.navigate('/products?q=PRO-006-03')
    expect(await screen.findByRole('link', { name: 'Computadora portátil - M / Rojo' })).toBeTruthy()
  })

  it('a variant says what it is and leads to its parent', async () => {
    const { router } = await createEveryVariant()
    await userEvent.click(screen.getByRole('link', { name: 'Computadora portátil - M / Rojo' }))
    await userEvent.click(await screen.findByRole('link', { name: 'Computadora portátil' }))
    await waitFor(() => expect(router.state.location.pathname).toBe(LAPTOP))
  })

  it('the parent is edited without stock or availability, which are of its variants', async () => {
    const { router, writes } = await createEveryVariant()
    await router.navigate(`${LAPTOP}/edit`)
    await screen.findByText(/^Las existencias, el código de barras y la disponibilidad están en cada variante/)
    expect(screen.queryByLabelText('Controlar existencias')).toBeNull()
    expect(screen.queryByLabelText('Disponible para ventas')).toBeNull()
    await waitFor(() => expect(screen.getByLabelText<HTMLSelectElement>(/^Categoría/).options.length).toBeGreaterThan(1))
    await userEvent.type(field(/^Nombre/), ' 14')
    await userEvent.click(button('Guardar cambios'))
    await waitFor(() => expect(writes.at(-1)).toMatchObject({ name: 'Computadora portátil 14', trackInventory: false, availableForSale: false, availableForPurchase: false }))
  })

  it('only whoever creates and edits items sees it, and never in a service', async () => {
    const { router } = setup(LAPTOP, ['PRODUCTS_READ', 'PRODUCTS_UPDATE'])
    await screen.findByRole('link', { name: 'Editar' })
    expect(screen.queryByRole('link', { name: 'Crear variantes' })).toBeNull()
    await router.navigate(`${LAPTOP}/variants/new`)
    expect(await screen.findByRole('heading', { name: 'Sin acceso' })).toBeTruthy()
  })

  it('a service has none', async () => {
    setup(`${SERVICE}/variants/new`)
    expect(await screen.findByText('Solo un producto que no sea una variante puede tener variantes.')).toBeTruthy()
  })
})
