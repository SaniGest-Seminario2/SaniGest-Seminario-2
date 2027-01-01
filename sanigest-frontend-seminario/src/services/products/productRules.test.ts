import { describe, expect, it } from 'vitest'
import { formatMoney } from '@/shared/lib/money'
import { compareQuantities, formatQuantity, normalizeQuantity, subtractQuantities } from '@/shared/lib/quantity'
import { toCreateProductRequest, toProductFormValues, toProductInput } from './productMappers'
import { calculatePricing, calculateStockValue, formatMargin, isBelowCost } from './pricing'
import { BARCODE_MESSAGE, PRICE_POSITIVE, PRODUCT_FORM_DEFAULTS, productSchema, SKU_MESSAGE, type ProductFormInput } from '@/schemas/products'
import type { ProductDetail } from '@/types/products'

describe('pricing', () => {
  const priceProduct = (price: string, cost: string, taxRate = '18.00') => calculatePricing({ price, cost, taxRate })

  it('18%, 16% and exempt', () => {
    expect(priceProduct('350.00', '250.00')).toEqual({ finalPrice: '413.00', grossProfit: '100.00', grossMargin: '28.57' })
    expect(priceProduct('350.00', '250.00', '16.00').finalPrice).toBe('406.00')
    expect(priceProduct('350.00', '250.00', '0.00').finalPrice).toBe('350.00')
  })

  it('half a cent: HALF_UP, also for negatives', () => {
    // 0.25 × 1.18 = 0.295; 1.25 × 1.18 = 1.475 (in floating point it would give 1.47).
    expect(priceProduct('0.25', '0').finalPrice).toBe('0.30')
    expect(priceProduct('1.25', '0').finalPrice).toBe('1.48')
    // 0.01 / 8.00 = 0.125%.
    expect(priceProduct('8.00', '7.99').grossMargin).toBe('0.13')
    expect(priceProduct('8.00', '8.01').grossMargin).toBe('-0.13')
  })

  it('price 0 or empty: no margin', () => {
    expect(priceProduct('0.00', '10.00')).toEqual({ finalPrice: '0.00', grossProfit: '-10.00', grossMargin: null })
    expect(priceProduct('', '0.00')).toEqual({ finalPrice: '0.00', grossProfit: '0.00', grossMargin: null })
    expect(formatMargin(null)).toBe('—')
    expect(formatMargin('28.57')).toBe('28.57%')
  })

  it('loss', () => {
    expect(priceProduct('100.00', '1250.50')).toMatchObject({ grossProfit: '-1150.50', grossMargin: '-1150.50' })
    expect(formatMoney('-1150.5')).toBe('RD$ -1,150.50')
    expect(isBelowCost('100.00', '100.01')).toBe(true)
    expect(isBelowCost('100.00', '100.00')).toBe(false)
  })

  it('large amounts without losing cents', () => {
    expect(priceProduct('9999999999999.99', '0.01')).toEqual({
      finalPrice: '11799999999999.99', grossProfit: '9999999999999.98', grossMargin: '100.00',
    })
  })

  it('stock value with decimal quantities', () => {
    expect(calculateStockValue('120', '250.00')).toBe('30000.00')
    expect(calculateStockValue('0.5', '0.01')).toBe('0.01')
    expect(calculateStockValue('0', '99.99')).toBe('0.00')
  })
})

describe('quantities', () => {
  it('normalizes, compares and formats without floating point', () => {
    expect(normalizeQuantity(' 1,250.50 ')).toBe('1250.5')
    expect(normalizeQuantity('007.00')).toBe('7')
    for (const invalid of ['', '-1', 'abc', '1.2.3', '.5', '1e3', '1234567890123']) expect(normalizeQuantity(invalid)).toBeNull()
    expect(compareQuantities('10', '9.99')).toBe(1)
    expect(compareQuantities('0.3', '0.3')).toBe(0)
    expect(compareQuantities('0.29', '0.3')).toBe(-1)
    expect(formatQuantity('1234.50')).toBe('1,234.5')
    expect(subtractQuantities('10', '9.99')).toBe('0.01')
    expect(subtractQuantities('0.3', '0.1')).toBe('0.2')
    expect(subtractQuantities('5', '5.00')).toBe('0')
  })
})

const valid: ProductFormInput = { ...PRODUCT_FORM_DEFAULTS, name: 'Papel', category: 'OTHER', price: '350.00', minStock: '5' }

function errorsOf(overrides: Partial<ProductFormInput>, decimals = 2): Record<string, string> {
  const result = productSchema(decimals).safeParse({ ...valid, ...overrides })
  return result.success ? {} : Object.fromEntries(result.error.issues.map((issue) => [issue.path.join('.'), issue.message]))
}

describe('productSchema', () => {
  it('name, category and price required; the price must be greater than 0', () => {
    expect(errorsOf({ name: ' ', price: '' })).toEqual({ name: 'Es obligatorio', price: 'Es obligatorio' })
    expect(errorsOf({ price: '0.00' })).toEqual({ price: PRICE_POSITIVE })
    expect(Object.keys(errorsOf({ category: '' }))).toEqual(['category'])
  })

  it('lengths', () => {
    expect(errorsOf({ name: 'a'.repeat(201) }).name).toMatch(/200/)
    expect(errorsOf({ sku: 'a'.repeat(51) }).sku).toMatch(/50/)
    expect(errorsOf({ barcode: '1'.repeat(51) }).barcode).toMatch(/50/)
    expect(errorsOf({ description: 'a'.repeat(1001) }).description).toMatch(/1000/)
  })

  it('SKU and barcode format; both optional', () => {
    expect(errorsOf({ sku: 'PAP A4', barcode: '746#1' })).toEqual({ sku: SKU_MESSAGE, barcode: BARCODE_MESSAGE })
    expect(errorsOf({ sku: 'PAP-A4_1.0/B', barcode: '7460-001' })).toEqual({})
    expect(errorsOf({ sku: '', barcode: '' })).toEqual({})
  })

  it('category and unit depending on the type', () => {
    expect(errorsOf({ category: 'CONSULTING', unit: 'HOUR' })).toEqual({
      category: 'No corresponde al tipo de artículo', unit: 'No corresponde al tipo de artículo',
    })
    expect(errorsOf({ type: 'SERVICE', category: 'CONSULTING', unit: 'HOUR' })).toEqual({})
    expect(errorsOf({ type: 'SERVICE', category: 'OTHER', unit: 'UNIT' })).toEqual({ unit: 'No corresponde al tipo de artículo' })
  })

  it('maximum lower than the minimum (compared as a number, not as text)', () => {
    expect(errorsOf({ minStock: '10', maxStock: '9' }).maxStock).toBe('Debe ser mayor o igual que el stock mínimo')
    expect(errorsOf({ minStock: '9', maxStock: '10' })).toEqual({})
    expect(errorsOf({ minStock: '9', maxStock: '9.00' })).toEqual({})
    expect(errorsOf({ minStock: '', maxStock: '1' })).toEqual({ minStock: 'Es obligatorio' })
  })

  it('quantities with the decimals from the settings', () => {
    expect(errorsOf({ minStock: '1.255' }).minStock).toBe('Debe tener como máximo 2 decimales')
    expect(errorsOf({ minStock: '1.255' }, 3)).toEqual({})
    expect(errorsOf({ minStock: '1.5' }, 0).minStock).toBe('Debe ser un número entero')
    expect(errorsOf({ initialStock: '-1' }).initialStock).toBe('Debe ser una cantidad válida, mayor o igual que 0')
  })

  it('does not validate what is not in view', () => {
    const hidden = { minStock: 'x', maxStock: '-1', location: 'a'.repeat(500) }
    expect(errorsOf({ ...hidden, trackInventory: false })).toEqual({})
    expect(errorsOf({ ...hidden, type: 'SERVICE', unit: 'HOUR', barcode: '1'.repeat(99) })).toEqual({})
  })
})

const parseValues = (overrides: Partial<ProductFormInput>) => productSchema(2).parse({ ...valid, ...overrides })

describe('mappers', () => {
  it('product creation: only what has a value, with the initial stock', () => {
    expect(toCreateProductRequest(parseValues({ name: ' Papel ', initialStock: '1,200.50', minStock: '05', location: ' A1 ' }))).toEqual({
      type: 'PRODUCT', name: 'Papel', category: 'OTHER', unit: 'UNIT', cost: '0.00', price: '350.00', taxRate: '18.00', trackInventory: true, tracking: 'NONE',
      status: 'ACTIVE', availableForSale: true, availableForPurchase: true, initialStock: '1200.5', minStock: '5', location: 'A1',
    })
  })

  it('by lot there is no initial stock: it enters with a purchase or a count', () => {
    const body = toCreateProductRequest(parseValues({ tracking: 'LOT', initialStock: '10' }))
    expect(body.tracking).toBe('LOT')
    expect(body).not.toHaveProperty('initialStock')
    expect(toCreateProductRequest(parseValues({ tracking: 'LOT', trackInventory: false }))).not.toHaveProperty('tracking')
  })

  it('`initialStock` only on creation', () => {
    expect(toProductInput(parseValues({ initialStock: '10' }))).not.toHaveProperty('initialStock')
  })

  it('without inventory tracking and on services their fields are not sent', () => {
    const stock = { initialStock: '10', minStock: '5', maxStock: '20', location: 'A1', barcode: '746' }
    const untracked = toCreateProductRequest(parseValues({ ...stock, trackInventory: false }))
    const service = toCreateProductRequest(parseValues({ ...stock, type: 'SERVICE', unit: 'HOUR' }))
    for (const body of [untracked, service]) {
      expect(body.trackInventory).toBe(false)
      for (const key of ['initialStock', 'minStock', 'maxStock', 'location']) expect(body).not.toHaveProperty(key)
    }
    expect(untracked.barcode).toBe('746')
    expect(service).not.toHaveProperty('barcode')
  })

  it('detail → form → PUT keeps the data', () => {
    const detail: ProductDetail = {
      id: 'p', companyId: 1, version: 3, type: 'PRODUCT', name: 'Papel', sku: 'PRO-1', category: 'OTHER', barcode: null,
      unit: 'BOX', description: null, cost: '1.00', price: '2.00', taxRate: '0.00', taxExempt: true, trackInventory: true, tracking: 'NONE', warrantyMonths: null, minStock: '5.00',
      maxStock: null, location: null, mainSupplierId: 's-1', mainSupplierName: null, status: 'INACTIVE',
      availableForSale: false, availableForPurchase: true, finalPrice: '2.00', grossProfit: '1.00', grossMargin: '50.00',
      currentStock: '7', inTransit: '0', stockStatus: 'AVAILABLE', stockValue: '7.00', createdBy: 'u', createdAt: '2026-01-10T14:00:00Z', updatedAt: '2026-01-10T14:00:00Z',
    }
    expect(toProductInput(productSchema(2).parse(toProductFormValues(detail)))).toEqual({
      type: 'PRODUCT', name: 'Papel', sku: 'PRO-1', category: 'OTHER', unit: 'BOX', cost: '1.00', price: '2.00', taxRate: '0.00', taxExempt: true,
      trackInventory: true, tracking: 'NONE', minStock: '5', mainSupplierId: 's-1', status: 'INACTIVE', availableForSale: false, availableForPurchase: true,
    })
    const zeroRated = toProductInput(productSchema(2).parse(toProductFormValues({ ...detail, taxExempt: false })))
    expect(zeroRated.taxRate).toBe('0.00')
    expect(zeroRated).not.toHaveProperty('taxExempt')
  })
})
