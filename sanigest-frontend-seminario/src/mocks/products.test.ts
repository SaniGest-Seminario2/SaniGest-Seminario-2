import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import type { ProductDetail, ProductListItem, ProductSummary } from '@/features/products/model/types'
import type { Page } from '@/shared/api'
import { apiUrl, server } from '@/test/server'
import { createProductsHandlers, PRODUCTS_SEED_EXTRA, resetProductsMock, stockStatusOf } from './products'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => server.use(...createProductsHandlers({ latencyMs: 0 })))
afterEach(() => { server.resetHandlers(); resetProductsMock() })
afterAll(() => server.close())

async function call<T = ProductDetail>(method: string, path: string, body?: unknown) {
  const response = await fetch(apiUrl(`/companies/${path}`), {
    method, headers: { Authorization: 'Bearer t', 'Content-Type': 'application/json' }, body: body === undefined ? undefined : JSON.stringify(body),
  })
  const json = await response.json() as { message: string; data: T }
  return { status: response.status, message: json.message, data: json.data }
}
const list = async (query = '', company = 1) => (await call<Page<ProductListItem>>('GET', `${company}/products?size=100${query}`)).data
const summary = async (company = 1) => (await call<ProductSummary>('GET', `${company}/products/summary`)).data

const TOTAL = 6 + PRODUCTS_SEED_EXTRA
const INPUT = {
  type: 'PRODUCT', name: 'Nuevo', category: 'OTHER', unit: 'UNIT', cost: '10.00', price: '20.00', taxRate: '18.00', trackInventory: true,
  minStock: '5',
  status: 'ACTIVE', availableForSale: true, availableForPurchase: true,
}

describe('products mock: list and summary', () => {
  it('starts with the mockup and deterministic data covering every status', async () => {
    const all = await list()
    expect(all.totalElements).toBe(TOTAL)
    expect(all.items.find((p) => p.sku === 'PRO-005')).toMatchObject({
      name: 'Cartucho de tinta', cost: '850.00', price: '1250.00', currentStock: '3', minStock: '5', stockStatus: 'LOW',
    })
    expect(new Set(all.items.map((p) => p.stockStatus))).toEqual(new Set(['AVAILABLE', 'AT_MINIMUM', 'LOW', 'OUT_OF_STOCK', null]))
    expect(all.items.some((p) => p.status === 'INACTIVE')).toBe(true)
    expect(all.items.some((p) => p.type === 'PRODUCT' && p.currentStock === null)).toBe(true)
    resetProductsMock()
    expect(await list()).toEqual(all)
  })

  it('the summary matches the filters and counts what was created', async () => {
    const count = async (query: string) => (await list(query)).totalElements
    const before = await summary()
    expect(before).toEqual({
      total: TOTAL, products: await count('&type=PRODUCT'), services: await count('&type=SERVICE'),
      lowOrOutOfStock: await count('&stockStatus=LOW') + await count('&stockStatus=OUT_OF_STOCK') + await count('&stockStatus=AT_MINIMUM'),
    })
    await call('POST', '1/products', INPUT)
    expect(await summary()).toEqual({
      ...before, total: before.total + 1, products: before.products + 1, lowOrOutOfStock: before.lowOrOutOfStock + 1,
    })
    expect((await summary(2)).total).toBe(TOTAL)
  })

  it('searches by name, SKU and category without accents, and combines filters', async () => {
    expect((await list('&q=bond')).items.map((p) => p.name)).toEqual(['Papel bond A4'])
    expect((await list('&q=pro-006')).items.map((p) => p.name)).toEqual(['Computadora portátil'])
    const technology = await list('&q=tecnologia')
    expect(technology.totalElements).toBeGreaterThan(1)
    expect(technology.items.every((p) => p.category === 'TECHNOLOGY')).toBe(true)
    expect((await list('&q=tecnologia&stockStatus=OUT_OF_STOCK')).items.every((p) => p.currentStock === '0')).toBe(true)
    expect((await list('&type=SERVICE&stockStatus=LOW')).totalElements).toBe(0)
    expect((await list('&status=INACTIVE')).items.every((p) => p.status === 'INACTIVE')).toBe(true)
  })

  it('400 with invalid filters', async () => {
    const bad = await call<string>('GET', '1/products?type=X&stockStatus=Y')
    expect(bad.status).toBe(400)
    expect(bad.data).toBe('type: Valor no permitido. Valores: PRODUCT, SERVICE; '
      + 'stockStatus: Valor no permitido. Valores: AVAILABLE, AT_MINIMUM, LOW, OUT_OF_STOCK')
  })

  it('stock status', () => {
    expect([stockStatusOf('0', '0'), stockStatusOf('4.99', '5'), stockStatusOf('5', '5'), stockStatusOf('10', '9'), stockStatusOf('1', null)])
      .toEqual(['OUT_OF_STOCK', 'LOW', 'AT_MINIMUM', 'AVAILABLE', 'AVAILABLE'])
  })
})

describe('products mock: creation and editing', () => {
  it('201: generates the SKU, calculates the amounts and returns null where empty', async () => {
    const created = await call('POST', '1/products', { ...INPUT, initialStock: '3' })
    expect(created.status).toBe(201)
    expect(created.data).toMatchObject({
      sku: 'PRO-032', finalPrice: '23.60', grossProfit: '10.00', grossMargin: '50.00', currentStock: '3', stockStatus: 'LOW',
      stockValue: '30.00', version: 0, category: 'OTHER', barcode: null, maxStock: null, mainSupplierId: null, mainSupplierName: null,
    })
    expect((await call('GET', `1/products/${created.data.id}`)).data).toEqual(created.data)
    expect((await call('GET', `2/products/${created.data.id}`)).status).toBe(404)
  })

  it('duplicate SKU: 409 case-insensitively, only within the same company', async () => {
    expect((await call('POST', '1/products', { ...INPUT, sku: 'nuevo-1' })).status).toBe(201)
    expect((await call('POST', '1/products', { ...INPUT, sku: 'NUEVO-1' })).status).toBe(409)
    expect((await call('POST', '2/products', { ...INPUT, sku: 'NUEVO-1' })).status).toBe(201)
  })

  it('400: what does not apply to the type, data types and maximum lower than the minimum', async () => {
    const detail = async (body: object) => (await call<string>('POST', '1/products', { ...INPUT, ...body })).data
    expect(await detail({ type: 'SERVICE', unit: 'HOUR', barcode: '1', minStock: undefined }))
      .toBe('barcode: Solo aplica a productos; trackInventory: Solo aplica a productos')
    expect(await detail({ trackInventory: false, initialStock: '1', minStock: undefined })).toBe('initialStock: Solo aplica si se controlan existencias')
    expect(await detail({ price: 20, extra: 1 })).toBe('extra: campo no permitido; price: Debe ser texto')
    expect(await detail({ maxStock: '4' })).toBe('maxStock: Debe ser mayor o igual que el stock mínimo')
    expect(await detail({ category: undefined, minStock: undefined, price: '0.00' }))
      .toBe('price: Debe ser mayor que 0; category: Es obligatorio; minStock: Es obligatorio')
  })

  it("PUT: increments `version`; 409 with the old one or with another product's SKU, with the same message", async () => {
    const { id, sku } = (await list('&q=PRO-004')).items[0]
    const path = `1/products/${id}`
    const updated = await call('PUT', path, { ...INPUT, sku, version: 0 })
    expect(updated).toMatchObject({ status: 200, data: { version: 1, name: 'Nuevo', sku, currentStock: '120' } })
    const stale = await call('PUT', path, { ...INPUT, sku, version: 0 })
    const duplicated = await call('PUT', path, { ...INPUT, sku: 'PRO-005', version: 1 })
    expect([stale.status, duplicated.status]).toEqual([409, 409])
    expect(stale.message).toBe(duplicated.message)
  })

  it('PUT: no initial stock, no type change and no turning off tracking with stock', async () => {
    const { id } = (await list('&q=PRO-004')).items[0]
    const put = async (body: object) => (await call<string>('PUT', `1/products/${id}`, { ...INPUT, version: 0, ...body })).data
    expect(await put({ initialStock: '5' })).toBe('initialStock: campo no permitido')
    expect(await put({ trackInventory: false, minStock: undefined })).toBe('trackInventory: No se puede desactivar mientras haya existencias')
    expect(await put({ type: 'SERVICE', unit: 'HOUR', trackInventory: false })).toContain('type: No se puede cambiar el tipo de artículo')
    const empty = (await list('&q=PRO-006')).items[0]
    expect((await call('PUT', `1/products/${empty.id}`, { ...INPUT, version: 0, trackInventory: false, minStock: undefined })))
      .toMatchObject({ status: 200, data: { currentStock: null, stockStatus: null } })
  })
})
