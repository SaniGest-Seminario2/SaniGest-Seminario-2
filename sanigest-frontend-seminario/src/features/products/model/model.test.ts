import { describe, expect, it } from 'vitest'
import { formatMoney } from '@/shared/lib/money'
import { compareQuantities, formatQuantity, normalizeQuantity, subtractQuantities } from '@/shared/lib/quantity'
import { toCreateProductRequest, toProductFormValues, toProductInput } from './mappers'
import { calculatePricing, calculateStockValue, formatMargin, isBelowCost } from './pricing'
import { BARCODE_MESSAGE, PRICE_POSITIVE, PRODUCT_FORM_DEFAULTS, productSchema, SKU_MESSAGE, type ProductFormInput } from './schemas'
import type { ProductDetail } from './types'

describe('pricing', () => {
  const pricing = (price: string, cost: string, taxRate = '18.00') => calculatePricing({ price, cost, taxRate })

  it('18%, 16% y exento', () => {
    expect(pricing('350.00', '250.00')).toEqual({ finalPrice: '413.00', grossProfit: '100.00', grossMargin: '28.57' })
    expect(pricing('350.00', '250.00', '16.00').finalPrice).toBe('406.00')
    expect(pricing('350.00', '250.00', '0.00').finalPrice).toBe('350.00')
  })

  it('medio centavo: HALF_UP, también en negativo', () => {
    // 0.25 × 1.18 = 0.295; 1.25 × 1.18 = 1.475 (in floating point it would give 1.47).
    expect(pricing('0.25', '0').finalPrice).toBe('0.30')
    expect(pricing('1.25', '0').finalPrice).toBe('1.48')
    // 0.01 / 8.00 = 0.125%.
    expect(pricing('8.00', '7.99').grossMargin).toBe('0.13')
    expect(pricing('8.00', '8.01').grossMargin).toBe('-0.13')
  })

  it('precio 0 o vacío: sin margen', () => {
    expect(pricing('0.00', '10.00')).toEqual({ finalPrice: '0.00', grossProfit: '-10.00', grossMargin: null })
    expect(pricing('', '0.00')).toEqual({ finalPrice: '0.00', grossProfit: '0.00', grossMargin: null })
    expect(formatMargin(null)).toBe('—')
    expect(formatMargin('28.57')).toBe('28.57%')
  })

  it('pérdida', () => {
    expect(pricing('100.00', '1250.50')).toMatchObject({ grossProfit: '-1150.50', grossMargin: '-1150.50' })
    expect(formatMoney('-1150.5')).toBe('RD$ -1,150.50')
    expect(isBelowCost('100.00', '100.01')).toBe(true)
    expect(isBelowCost('100.00', '100.00')).toBe(false)
  })

  it('importes grandes sin perder centavos', () => {
    expect(pricing('9999999999999.99', '0.01')).toEqual({
      finalPrice: '11799999999999.99', grossProfit: '9999999999999.98', grossMargin: '100.00',
    })
  })

  it('valor de las existencias con cantidades decimales', () => {
    expect(calculateStockValue('120', '250.00')).toBe('30000.00')
    expect(calculateStockValue('0.5', '0.01')).toBe('0.01')
    expect(calculateStockValue('0', '99.99')).toBe('0.00')
  })
})

describe('cantidades', () => {
  it('normaliza, compara y da formato sin coma flotante', () => {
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
  it('nombre, categoría y precio obligatorios; el precio debe ser mayor que 0', () => {
    expect(errorsOf({ name: ' ', price: '' })).toEqual({ name: 'Es obligatorio', price: 'Es obligatorio' })
    expect(errorsOf({ price: '0.00' })).toEqual({ price: PRICE_POSITIVE })
    expect(Object.keys(errorsOf({ category: '' }))).toEqual(['category'])
  })

  it('longitudes', () => {
    expect(errorsOf({ name: 'a'.repeat(201) }).name).toMatch(/200/)
    expect(errorsOf({ sku: 'a'.repeat(51) }).sku).toMatch(/50/)
    expect(errorsOf({ barcode: '1'.repeat(51) }).barcode).toMatch(/50/)
    expect(errorsOf({ description: 'a'.repeat(1001) }).description).toMatch(/1000/)
  })

  it('formato del SKU y del código de barras; ambos opcionales', () => {
    expect(errorsOf({ sku: 'PAP A4', barcode: '746#1' })).toEqual({ sku: SKU_MESSAGE, barcode: BARCODE_MESSAGE })
    expect(errorsOf({ sku: 'PAP-A4_1.0/B', barcode: '7460-001' })).toEqual({})
    expect(errorsOf({ sku: '', barcode: '' })).toEqual({})
  })

  it('categoría y unidad según el tipo', () => {
    expect(errorsOf({ category: 'CONSULTING', unit: 'HOUR' })).toEqual({
      category: 'No corresponde al tipo de artículo', unit: 'No corresponde al tipo de artículo',
    })
    expect(errorsOf({ type: 'SERVICE', category: 'CONSULTING', unit: 'HOUR' })).toEqual({})
    expect(errorsOf({ type: 'SERVICE', category: 'OTHER', unit: 'UNIT' })).toEqual({ unit: 'No corresponde al tipo de artículo' })
  })

  it('máximo menor que el mínimo (comparado como número, no como texto)', () => {
    expect(errorsOf({ minStock: '10', maxStock: '9' }).maxStock).toBe('Debe ser mayor o igual que el stock mínimo')
    expect(errorsOf({ minStock: '9', maxStock: '10' })).toEqual({})
    expect(errorsOf({ minStock: '9', maxStock: '9.00' })).toEqual({})
    expect(errorsOf({ minStock: '', maxStock: '1' })).toEqual({ minStock: 'Es obligatorio' })
  })

  it('cantidades con los decimales de la configuración', () => {
    expect(errorsOf({ minStock: '1.255' }).minStock).toBe('Debe tener como máximo 2 decimales')
    expect(errorsOf({ minStock: '1.255' }, 3)).toEqual({})
    expect(errorsOf({ minStock: '1.5' }, 0).minStock).toBe('Debe ser un número entero')
    expect(errorsOf({ initialStock: '-1' }).initialStock).toBe('Debe ser una cantidad válida, mayor o igual que 0')
  })

  it('no valida lo que no está a la vista', () => {
    const hidden = { minStock: 'x', maxStock: '-1', location: 'a'.repeat(500) }
    expect(errorsOf({ ...hidden, trackInventory: false })).toEqual({})
    expect(errorsOf({ ...hidden, type: 'SERVICE', unit: 'HOUR', barcode: '1'.repeat(99) })).toEqual({})
  })
})

const parse = (overrides: Partial<ProductFormInput>) => productSchema(2).parse({ ...valid, ...overrides })

describe('mappers', () => {
  it('alta de producto: solo lo que tiene valor, con la existencia inicial', () => {
    expect(toCreateProductRequest(parse({ name: ' Papel ', initialStock: '1,200.50', minStock: '05', location: ' A1 ' }))).toEqual({
      type: 'PRODUCT', name: 'Papel', category: 'OTHER', unit: 'UNIT', cost: '0.00', price: '350.00', taxRate: '18.00', trackInventory: true,
      status: 'ACTIVE', availableForSale: true, availableForPurchase: true, initialStock: '1200.5', minStock: '5', location: 'A1',
    })
  })

  it('`initialStock` solo en el alta', () => {
    expect(toProductInput(parse({ initialStock: '10' }))).not.toHaveProperty('initialStock')
  })

  it('sin control de inventario y en servicios no se envían sus campos', () => {
    const stock = { initialStock: '10', minStock: '5', maxStock: '20', location: 'A1', barcode: '746' }
    const untracked = toCreateProductRequest(parse({ ...stock, trackInventory: false }))
    const service = toCreateProductRequest(parse({ ...stock, type: 'SERVICE', unit: 'HOUR' }))
    for (const body of [untracked, service]) {
      expect(body.trackInventory).toBe(false)
      for (const key of ['initialStock', 'minStock', 'maxStock', 'location']) expect(body).not.toHaveProperty(key)
    }
    expect(untracked.barcode).toBe('746')
    expect(service).not.toHaveProperty('barcode')
  })

  it('detalle → formulario → PUT conserva los datos', () => {
    const detail: ProductDetail = {
      id: 'p', companyId: 1, version: 3, type: 'PRODUCT', name: 'Papel', sku: 'PRO-1', category: 'OTHER', barcode: null,
      unit: 'BOX', description: null, cost: '1.00', price: '2.00', taxRate: '0.00', taxExempt: true, trackInventory: true, minStock: '5.00',
      maxStock: null, location: null, mainSupplierId: 's-1', mainSupplierName: null, status: 'INACTIVE',
      availableForSale: false, availableForPurchase: true, finalPrice: '2.00', grossProfit: '1.00', grossMargin: '50.00',
      currentStock: '7', stockStatus: 'AVAILABLE', stockValue: '7.00', createdBy: 'u', createdAt: null, updatedAt: null,
    }
    expect(toProductInput(productSchema(2).parse(toProductFormValues(detail)))).toEqual({
      type: 'PRODUCT', name: 'Papel', sku: 'PRO-1', category: 'OTHER', unit: 'BOX', cost: '1.00', price: '2.00', taxRate: '0.00', taxExempt: true,
      trackInventory: true, minStock: '5', mainSupplierId: 's-1', status: 'INACTIVE', availableForSale: false, availableForPurchase: true,
    })
    const zeroRated = toProductInput(productSchema(2).parse(toProductFormValues({ ...detail, taxExempt: false })))
    expect(zeroRated.taxRate).toBe('0.00')
    expect(zeroRated).not.toHaveProperty('taxExempt')
  })
})
