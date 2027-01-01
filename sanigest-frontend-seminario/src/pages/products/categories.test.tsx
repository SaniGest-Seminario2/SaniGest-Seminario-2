// @vitest-environment jsdom
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http } from 'msw'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { FILE_LABEL } from '@/constants/dataImport'
import { createProductsHandlers, resetProductsMock } from '@/mocks/products'
import { writeXlsx, XLSX_TYPE } from '@/shared/lib/xlsx/writeXlsx'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { tokenReceived } from '@/store/slices/authSlice'
import { makeStore } from '@/store/store'
import { routes } from '@/test/routes'
import { apiUrl, fail, ok, permissionsHandler, server } from '@/test/server'

/** Categories and brands: their screen, and the ones an Excel file brings. */

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => vi.stubEnv('VITE_FEATURE_PRODUCTS', 'true'))
afterEach(() => {
  server.resetHandlers()
  resetProductsMock()
  vi.unstubAllEnvs()
})
afterAll(() => server.close())

const ALL = ['PRODUCTS_READ', 'PRODUCTS_CREATE', 'PRODUCTS_UPDATE', 'COMPANY_READ']

function setup(path: string, permissions = ALL) {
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
  render(<Provider store={store}><RouterProvider router={createMemoryRouter(routes[0].children ?? [], { initialEntries: [path] })} /></Provider>)
}

const dialog = () => within(screen.getByRole('dialog'))
const click = (name: string) => userEvent.click(screen.getByRole('button', { name }))
const save = (name: string) => userEvent.click(dialog().getByRole('button', { name }))
const rowsOf = async (table: string) => (await within(await screen.findByRole('table', { name: table })).findAllByRole('row')).slice(1)
  .map((row) => within(row).getAllByRole('cell').slice(0, -1).map((cell) => cell.textContent))

async function addSubcategory(name: string, parent: string) {
  // The button is disabled until the categories have loaded.
  await waitFor(() => expect(screen.getByRole('button', { name: '+ Nueva categoría' })).toHaveProperty('disabled', false))
  await click('+ Nueva categoría')
  await userEvent.type(dialog().getByLabelText(/^Nombre/), name)
  await userEvent.selectOptions(dialog().getByLabelText('Dentro de'), parent)
  await save('Guardar categoría')
  await screen.findByText(`Se guardó ${name}.`)
}

describe('the screen', () => {
  it('starts with the system\u2019s and adds a subcategory, which takes the type of its category', async () => {
    setup('/products')
    await userEvent.click(await screen.findByRole('link', { name: 'Categorías y marcas' }))
    await screen.findByRole('cell', { name: 'Tecnología' })
    expect((await rowsOf('Categorías')).map(([name]) => name)).toEqual(['Alimentos y bebidas', 'Consultoría', 'Mantenimiento', 'Materiales de oficina',
      'Mercancías', 'Otros', 'Servicios profesionales', 'Tecnología'])
    await click('+ Nueva categoría')
    await userEvent.selectOptions(dialog().getByLabelText('Dentro de'), 'Consultoría')
    const kind = dialog().getByLabelText(/^Se usa en/) as HTMLSelectElement
    expect([kind.value, kind.disabled]).toEqual(['SERVICE', true])
    await save('Cancelar')
    await addSubcategory('Portátiles', 'Tecnología')
    await waitFor(async () => expect((await rowsOf('Categorías')).at(-1)).toEqual(['Tecnología › Portátiles', 'Productos', 'Activa']))
  })

  it('warns which subcategories are deactivated with their category', async () => {
    setup('/products/categories')
    await rowsOf('Categorías')
    await addSubcategory('Portátiles', 'Tecnología')
    await click('Editar Tecnología')
    expect((dialog().getByLabelText('Dentro de') as HTMLSelectElement).disabled).toBe(true)
    await userEvent.click(dialog().getByLabelText('Activa'))
    expect(dialog().getByText('También se desactivarán sus subcategorías: Portátiles.')).toBeTruthy()
    await save('Guardar categoría')
    await waitFor(async () => expect((await rowsOf('Categorías')).slice(-2).map((cells) => cells[2])).toEqual(['Inactiva', 'Inactiva']))
  })

  it('a repeated name is said in its field, and someone else\u2019s change in the dialog', async () => {
    setup('/products/categories')
    expect(await screen.findByText('Todavía no hay marcas registradas.')).toBeTruthy()
    for (const expected of ['Se guardó HP.', 'Ya existe una marca con ese nombre en la empresa']) {
      await click('+ Nueva marca')
      await userEvent.type(dialog().getByLabelText(/^Nombre/), 'HP')
      await save('Guardar marca')
      expect(await screen.findByText(expected)).toBeTruthy()
    }
    await save('Cancelar')
    server.use(http.put(apiUrl('/companies/1/product-brands/:id'), () => fail(409)))
    await click('Editar HP')
    await save('Guardar marca')
    expect(await dialog().findByText(/Alguien la cambió/)).toBeTruthy()
  })

  it('without permission it is only read; if it does not load, it can be retried', async () => {
    setup('/products/categories', ['PRODUCTS_READ', 'COMPANY_READ'])
    server.use(http.get(apiUrl('/companies/1/product-categories'), () => fail(503), { once: true }))
    await userEvent.click(await screen.findByRole('button', { name: 'Reintentar' }))
    await screen.findByText('Tecnología')
    expect(screen.queryByRole('button', { name: /^(Editar|\+)/ })).toBeNull()
  })
})

describe('importing from Excel', () => {
  const chooseFile = async (...rows: string[][]) => {
    const headers = ['Nombre', 'Precio', 'Categoría', 'Subcategoría', 'Marca'].map((header) => ({ header, width: 10 }))
    const file = new File([writeXlsx([{ name: 'Datos', columns: headers, rows }])], 'datos.xlsx', { type: XLSX_TYPE })
    await waitFor(() => screen.getByLabelText(FILE_LABEL))
    await userEvent.upload(screen.getByLabelText(FILE_LABEL), file)
  }

  it('creates "Laptops" under "Tecnología", with its brand, and the item stays there', async () => {
    setup('/products/import')
    await chooseFile(['ThinkPad', '50000', 'Technology', 'Laptops', 'Lenovo'], ['Motor', '900', 'Repuestos', 'Motores', ''])
    expect(await screen.findByText('Categorías: Repuestos.')).toBeTruthy()
    expect(screen.getByText('Subcategorías: Technology › Laptops y Repuestos › Motores.')).toBeTruthy()
    expect(screen.getByText('Marcas: Lenovo.')).toBeTruthy()
    expect(screen.queryByRole('button', { name: /^Importar \d/ })).toBeNull()

    await click('Crear las que faltan')
    await userEvent.click(await screen.findByRole('button', { name: 'Importar 2 artículos' }))
    await screen.findByText('Se registraron 2 artículos.')
    await userEvent.click(screen.getByRole('link', { name: 'Ver artículos' }))
    await userEvent.type(await screen.findByLabelText('Buscar artículo'), 'laptops')
    await userEvent.click(await screen.findByRole('link', { name: 'ThinkPad' }))
    expect(await screen.findByText(/ · Tecnología › Laptops · Activo$/)).toBeTruthy()
    expect(screen.getByText('Lenovo')).toBeTruthy()
  })

  it('if one cannot be created, it says why and what was already created is not asked for again', async () => {
    setup('/products/import')
    server.use(http.post(apiUrl('/companies/1/product-brands'), () => fail(400, 'Error de validación', 'name: No vale')))
    await chooseFile(['ThinkPad', '50000', 'Tecnología', 'Laptops', 'Lenovo'])
    await userEvent.click(await screen.findByRole('button', { name: 'Crear las que faltan' }))
    expect((await screen.findByRole('alert')).textContent).toBe('No vale')
    expect(await screen.findByText('Marcas: Lenovo.')).toBeTruthy()
    await waitFor(() => expect(screen.queryByText(/^Subcategorías:/)).toBeNull())
  })

  it('without the permission to create them, it says whom to ask', async () => {
    setup('/products/import', ['PRODUCTS_READ', 'PRODUCTS_CREATE', 'COMPANY_READ'])
    await chooseFile(['ThinkPad', '50000', 'Tecnología', 'Laptops', ''])
    expect(await screen.findByText(/^Pide a un administrador/)).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Crear las que faltan' })).toBeNull()
  })
})
