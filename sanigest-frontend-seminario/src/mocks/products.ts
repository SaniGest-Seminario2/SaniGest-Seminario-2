import { delay, http, HttpResponse } from 'msw'
import {
  ADJUSTMENT_REASONS, countedProblem, needsDifference, NOTES_REQUIRED, stockDifference, type AdjustStockRequest, type StockAdjustment,
} from '@/services/inventory/stockAdjustments'
import { toCreateProductRequest } from '@/services/products/productMappers'
import { calculatePricing, calculateStockValue } from '@/services/products/pricing'
import { OWN_UNIT_FACTOR } from '@/services/products/units'
import { toApiPath } from '@/errors/fieldPaths'
import { combinationKey, describeValues, valuesOf } from '@/services/products/variants'
import { productSchema, type ProductFormInput } from '@/schemas/products'
import {
  PRODUCT_TYPES, STOCK_STATUSES, EXEMPT, TRACKINGS, unitsOf, type CreateProductRequest, type CreateVariantsRequest, type ProductAttribute,
  type ProductDetail, type ProductListItem, type ProductSummary, type ProductType, type ProductUnit, type StockStatus, type SystemCategoryCode,
} from '@/types/products'
import { TAX_RATES } from '@/types/documents'
import type {
  KardexEntry, KardexPage, StockMovement, RevalueStockRequest, StockRevaluation, StockLevel, StockLot, StockSerial,
} from '@/types/inventory'
import type { Warehouse } from '@/types/warehouses'
import { SERIAL_STATUSES } from '@/services/inventory/serials'
import { apiBaseUrl } from '@/shared/config/env'
import { translator } from '@/shared/i18n'
import { todayIso } from '@/shared/lib/businessDate'
import { subtractMoney } from '@/shared/lib/decimal'
import { addQuantities, compareQuantities, normalizeQuantity, QUANTITY_MAX_DECIMALS, subtractQuantities } from '@/shared/lib/quantity'
import {
  companyOf, normalizeText, listParams, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, pageOf, respondWith, splitVersion,
} from './mockSupport'
import { classificationProblems, classificationTexts, createProductCategoriesHandlers, mockCategoryId, resetProductCategoriesMock } from './productCategories'
import { createPriceListsHandlers, resetPriceListsMock } from './priceLists'
import { isInStock, resetSerialsMock, saveSerials, serialsOf } from './serials'
import { createStockTransferHandlers, inTransitOf, resetStockTransfersMock, type StockOfTransfers } from './stockTransfers'

/**
 * Simulated products and services backend, faithful to the contract of docs/api/products.md: for the tests (MSW in
 * Node) and, with VITE_MOCK_PRODUCTS, in the browser. It stores what is editable and the stock of each item; the list,
 * the summary and the calculated values are derived from there. Each company starts with the mockup's 6 items and
 * {@link PRODUCTS_SEED_EXTRA} more, always the same.
 *
 * It does not know the suppliers (they belong to the real API): `mainSupplierName` is always `null`. Nor the company's
 * settings:
 * in the quantities it accepts the maximum configurable number of decimals.
 */

const MOCK_CREATED_BY = '00000000-0000-4000-8000-00000000700a'
const ONLY_PRODUCT = 'Solo aplica a productos'
const ONLY_TRACKED = 'Solo aplica si se controlan existencias'
const TYPE_LOCKED = 'No se puede cambiar el tipo de artículo'
const HAS_STOCK = 'No se puede desactivar mientras haya existencias'
const LOT_HAS_STOCK = 'No se puede cambiar mientras haya existencias'
const server = translator('server')
const LOT_INITIAL_STOCK = 'Con lotes, las existencias entran con una compra o un conteo, no aquí'

const TEXT = ['type', 'name', 'sku', 'categoryId', 'brandId', 'barcode', 'unit', 'description', 'cost', 'price', 'taxRate',
  'initialStock', 'warehouseId', 'minStock', 'maxStock', 'location', 'mainSupplierId', 'status'] as const
const OPTIONAL_BOOLEAN = 'taxExempt'
const BOOLEANS = ['trackInventory', 'availableForSale', 'availableForPurchase'] as const
const REQUIRED_FIELDS = ['type', 'name', 'unit', 'cost', 'price', 'taxRate', 'status', ...BOOLEANS] as const
const TRACKED_FIELDS = ['initialStock', 'warehouseId', 'minStock', 'maxStock', 'location'] as const

type StoredProduct = Omit<CreateProductRequest, 'initialStock' | 'warehouseId' | 'sku'> & {
  id: string
  sku: string
  currentStock: string | null
  version: number
  createdAt: string
  updatedAt: string
  /** Of a variant. */
  parentId?: string
  /** Of a variant or of their parent. */
  attributes?: ProductAttribute[]
}
const isParent = (product: Pick<StoredProduct, 'attributes' | 'parentId'>) => product.attributes !== undefined && product.parentId === undefined

const store = new Map<number, StoredProduct[]>()
/** Adjustments per company: the result by idempotency key and its movements, from oldest to most recent. */
type StockAdjustments = { byKey: Map<string, StockAdjustment>; movements: (StockMovement & { productId: string; before: string; costs?: { from: string; to: string } })[] }
const adjustments = new Map<number, StockAdjustments>()

function adjustmentsOf(companyId: number): StockAdjustments {
  let current = adjustments.get(companyId)
  if (!current) adjustments.set(companyId, current = { byKey: new Map(), movements: [] })
  return current
}

/** The default warehouse of every simulated company. */
const WAREHOUSE_ID = '0b7f3a52-8c1d-4c55-9e0a-7d5f1c2b3a49'

type StoredLevel = { onHand: string; minStock: string | null; maxStock: string | null; location: string | null; version: number }
const warehouses = new Map<number, Warehouse[]>()
/** Of the warehouses other than the first one: that one has the rest of the total, without what is in transit, and the limits of the product's record. */
const levels = new Map<string, StoredLevel>()
/** Of the products controlled by lot, by warehouse. Only the adjustments change them: a simulated transfer does not move them. */
type StoredLot = Pick<StockLot, 'lot' | 'expiresOn' | 'onHand'>
const lots = new Map<string, StoredLot[]>()
const lotsOf = (companyId: number, warehouseId: string, productId: string) => lots.get(levelKey(companyId, warehouseId, productId)) ?? []
const isExpired = ({ expiresOn }: StoredLot) => expiresOn !== null && expiresOn < todayIso()

export function warehousesOf(companyId: number): Warehouse[] {
  let current = warehouses.get(companyId)
  if (!current) {
    warehouses.set(companyId, current = [
      { id: WAREHOUSE_ID, companyId, code: 'ALM-01', name: null, address: null, active: true, isDefault: true, version: 0 }])
  }
  return current
}

const levelKey = (companyId: number, warehouseId: string, productId: string) => `${companyId}:${warehouseId}:${productId}`
const othersOf = (companyId: number, productId: string) => warehousesOf(companyId).slice(1)
  .flatMap((warehouse) => levels.get(levelKey(companyId, warehouse.id, productId)) ?? [])

function levelOf(companyId: number, warehouseId: string, product: StoredProduct): StoredLevel | undefined {
  if (warehouseId !== WAREHOUSE_ID) return levels.get(levelKey(companyId, warehouseId, product.id))
  return {
    onHand: subtractQuantities(product.currentStock ?? '0', addQuantities(inTransitOf(companyId, product.id), ...othersOf(companyId, product.id).map((level) => level.onHand))),
    minStock: product.minStock ?? '0', maxStock: product.maxStock ?? null, location: product.location ?? null, version: product.version,
  }
}
const NEVER_THERE: StoredLevel = { onHand: '0', minStock: null, maxStock: null, location: null, version: 0 }

function toLevel(companyId: number, product: StoredProduct, warehouseId: string, level: StoredLevel): StockLevel {
  const expired = addQuantities('0', ...lotsOf(companyId, warehouseId, product.id).filter(isExpired).map((lot) => lot.onHand))
  return {
    productId: product.id, productName: product.name, sku: product.sku, unit: product.unit, tracking: product.tracking ?? 'NONE', warehouseId, reserved: '0', expired,
    available: subtractQuantities(level.onHand, expired), ...level,
    stockStatus: stockStatusOf(level.onHand, level.minStock),
  }
}

/** Applies an adjustment with the server's rules; the errors use the contract's paths. */
/** From oldest to most recent: the one the product was born with, its adjustments and its corrections of value. */
function movementsOf(companyId: number, product: StoredProduct): StockAdjustments['movements'] {
  const later = adjustmentsOf(companyId).movements.filter((movement) => movement.productId === product.id)
  const stock = later[0]?.before ?? product.currentStock
  const initial: StockAdjustments['movements'] = stock === null || compareQuantities(stock, '0') === 0 ? [] : [{
    id: product.id, productId: product.id, before: '0', kind: 'INITIAL', quantity: stock, stockAfter: stock, documentId: null,
    documentNumber: null, occurredAt: product.createdAt, reason: null, notes: null, warehouseId: WAREHOUSE_ID, missing: null, lots: [],
  }]
  return [...initial, ...later]
}

function kardexOf(companyId: number, product: StoredProduct, query: URLSearchParams): KardexPage {
  const movements = movementsOf(companyId, product)
  let cost = movements.find((movement) => movement.costs)?.costs?.from ?? product.cost
  let balance = { quantity: '0', value: '0.00' as string | null }
  const entries = movements.map((movement): KardexEntry => {
    const before = balance.value as string
    cost = movement.costs?.to ?? cost
    balance = { quantity: movement.stockAfter, value: calculateStockValue(movement.stockAfter, cost) }
    return {
      id: movement.id, date: movement.occurredAt.slice(0, 10), kind: movement.kind, documentId: movement.documentId, documentNumber: movement.documentNumber, partId: null,
      partNumber: null, warehouseId: movement.warehouseId, quantity: movement.quantity, missing: null, unitCost: cost,
      value: subtractMoney(balance.value as string, before), costDifference: null, balance, notes: movement.notes,
    }
  })
  const from = query.get('from') ?? ''
  const to = query.get('to') ?? '9999-12-31'
  const items = entries.filter((entry) => entry.date >= from && entry.date <= to && (!query.get('kind') || entry.kind === query.get('kind')))
  const none = { quantity: '0', value: '0.00' }
  return {
    items, page: 0, size: 20, totalElements: items.length, totalPages: Math.min(items.length, 1),
    opening: entries.findLast((entry) => entry.date < from)?.balance ?? none, closing: entries.findLast((entry) => entry.date <= to)?.balance ?? none,
  }
}

function adjustStock(companyId: number, key: string, body: AdjustStockRequest): { errors: string[] } | { result: StockAdjustment } {
  const current = adjustmentsOf(companyId)
  const repeated = current.byKey.get(key)
  if (repeated) return { result: repeated }
  if (!ADJUSTMENT_REASONS.includes(body.reason)) return { errors: ['reason: Es obligatorio'] }
  const errors = needsDifference(body.reason) && !body.notes ? [`notes: ${NOTES_REQUIRED}`] : []
  const products = productsOf(companyId)
  const warehouseId = body.warehouseId ?? WAREHOUSE_ID
  body.lines.forEach((line, index) => {
    const product = products.find((product) => product.id === line.productId)
    const byLot = product?.tracking === 'LOT'
    const bySerial = product?.tracking === 'SERIAL'
    if (bySerial) {
      if (!line.lot) errors.push(`lines[${index}].lot: ${server('serialRequired')}`)
      else if (!['0', '1'].includes(line.countedStock)) errors.push(`lines[${index}].countedStock: ${server('serialOneUnit')}`)
      else if (line.countedStock === '1' && isInStock(companyId, product.id, line.lot) && !isInStock(companyId, product.id, line.lot, warehouseId)) {
        errors.push(`lines[${index}].lot: ${server('serialInStock')}`)
      }
    }
    const lot = byLot ? lotsOf(companyId, warehouseId, product.id).find((lot) => lot.lot === (line.lot ?? null)) : undefined
    if (byLot && !line.lot && compareQuantities(line.countedStock, line.expectedStock) > 0) errors.push(`lines[${index}].lot: Indica el lote`)
    if (!byLot && !bySerial && line.lot) errors.push(`lines[${index}].lot: Este producto no se controla por lote`)
    if (byLot && body.reason === 'EXPIRED' && !(lot && isExpired(lot))) errors.push(`lines[${index}].lot: Este lote no está vencido`)
    const stock = !product || product.currentStock === null ? null
      : byLot ? lot?.onHand ?? '0' : bySerial ? String(Number(isInStock(companyId, product.id, line.lot ?? '', warehouseId))) : (levelOf(companyId, warehouseId, product) ?? NEVER_THERE).onHand
    const problem = stock === null ? 'El producto no existe o no controla existencias'
      : compareQuantities(stock, line.expectedStock) !== 0 ? `Las existencias cambiaron a ${stock} mientras contabas; vuelve a contar`
        : countedProblem(line.countedStock, stock, body.reason, QUANTITY_MAX_DECIMALS)
    if (problem) errors.push(`lines[${index}].countedStock: ${problem}`)
  })
  if (errors.length > 0) return { errors }

  const createdAt = new Date().toISOString()
  for (const { productId, lot = null, expiresOn, countedStock } of body.lines) {
    if (products.find((product) => product.id === productId)?.tracking !== 'LOT') continue
    const others = lotsOf(companyId, warehouseId, productId).filter((existing) => existing.lot !== lot)
    const before = lotsOf(companyId, warehouseId, productId).find((existing) => existing.lot === lot)
    lots.set(levelKey(companyId, warehouseId, productId), [
      ...others, { lot, expiresOn: expiresOn ?? before?.expiresOn ?? null, onHand: normalizeQuantity(countedStock) as string },
    ])
  }
  const changed = body.lines.filter((line) => compareQuantities(line.countedStock, line.expectedStock) !== 0)
  const result: StockAdjustment = {
    id: crypto.randomUUID(), number: `AJU-${String(current.byKey.size + 1).padStart(6, '0')}`,
    countedProducts: new Set(body.lines.map((line) => line.productId)).size, changedProducts: new Set(changed.map((line) => line.productId)).size, createdAt,
  }
  current.byKey.set(key, result)
  for (const { productId, lot = null, expectedStock, countedStock } of changed) {
    const counted = normalizeQuantity(countedStock) as string
    const product = productsOf(companyId).find((product) => product.id === productId) as StoredProduct
    if (product.tracking === 'SERIAL') {
      saveSerials(companyId, serializedProduct(product), [lot as string], counted === '1' ? { status: 'IN_STOCK', warehouseId } : { status: 'LOST' })
    }
    // The total: what there is in the other warehouses plus what was counted.
    const stockAfter = addQuantities(subtractQuantities(product.currentStock as string, expectedStock), counted)
    if (warehouseId !== WAREHOUSE_ID) {
      const level = levelOf(companyId, warehouseId, product) ?? NEVER_THERE
      levels.set(levelKey(companyId, warehouseId, productId), { ...level, onHand: addQuantities(subtractQuantities(level.onHand, expectedStock), counted) })
    }
    current.movements.push({
      id: crypto.randomUUID(), productId, before: product.currentStock as string, kind: 'ADJUSTMENT', quantity: stockDifference(counted, expectedStock),
      stockAfter, documentId: result.id, documentNumber: result.number, occurredAt: createdAt, reason: body.reason, notes: body.notes,
      warehouseId, missing: null,
      lots: (product.tracking ?? 'NONE') === 'NONE' ? [] : [{
        lot, expiresOn: lotsOf(companyId, warehouseId, productId).find((existing) => existing.lot === lot)?.expiresOn ?? null, quantity: stockDifference(counted, expectedStock),
      }],
    })
    store.set(companyId, productsOf(companyId).map((product) => (product.id === productId
      ? { ...product, currentStock: stockAfter, version: product.version + 1, updatedAt: createdAt } : product)))
  }
  return { result }
}

const serializedProduct = (product: StoredProduct) => ({ productId: product.id, productName: product.name, sku: product.sku })

/** Units with a serial number that enter or leave with a purchase or an invoice. The other products of those mocks do not move stock. */
export function moveMockSerials(companyId: number, productId: string, serials: readonly string[], sign: 1 | -1, warehouseId: string, changes: Partial<StockSerial>): void {
  const product = productsOf(companyId).find((product) => product.id === productId)
  if (!product || serials.length === 0) return
  saveSerials(companyId, serializedProduct(product), serials, changes)
  const count = String(serials.length)
  addToLevel(companyId, warehouseId, product, sign === 1 ? count : `-${count}`)
  const currentStock = sign === 1 ? addQuantities(product.currentStock ?? '0', count) : subtractQuantities(product.currentStock ?? '0', count)
  store.set(companyId, productsOf(companyId).map((product) => (product.id === productId ? { ...product, currentStock, version: product.version + 1 } : product)))
}
export const defaultWarehouseOf = (companyId: number) => (warehousesOf(companyId).find((warehouse) => warehouse.isDefault) as Warehouse).id

/** Adds to what a warehouse has. What the first one has is calculated. */
function addToLevel(companyId: number, warehouseId: string, product: StoredProduct, quantity: string): void {
  if (warehouseId === WAREHOUSE_ID) return
  const level = levelOf(companyId, warehouseId, product) ?? NEVER_THERE
  const onHand = quantity.startsWith('-') ? subtractQuantities(level.onHand, quantity.slice(1)) : addQuantities(level.onHand, quantity)
  levels.set(levelKey(companyId, warehouseId, product.id), { ...level, onHand })
}

const trackedProduct = (companyId: number, id: string) => productsOf(companyId).find((product) => product.id === id && product.currentStock !== null)

const stockOfTransfers: StockOfTransfers = {
  product: (companyId, id) => {
    const product = trackedProduct(companyId, id)
    return product ? { productName: product.name, sku: product.sku, unit: product.unit } : null
  },
  serials: (companyId, productId) => {
    const product = trackedProduct(companyId, productId) as StoredProduct
    if (product.tracking !== 'SERIAL') return null
    return {
      isIn: (warehouseId, serial) => isInStock(companyId, productId, serial, warehouseId),
      place: (serials, warehouseId) => saveSerials(companyId, serializedProduct(product), serials, { status: 'IN_STOCK', warehouseId }),
    }
  },
  isActive: (companyId, id) => warehousesOf(companyId).some((warehouse) => warehouse.id === id && warehouse.active),
  available: (companyId, warehouseId, id) => levelOf(companyId, warehouseId, trackedProduct(companyId, id) as StoredProduct)?.onHand ?? '0',
  move: (companyId, warehouseId, productId, quantity, { id, number }) => {
    const product = trackedProduct(companyId, productId) as StoredProduct
    const total = product.currentStock as string
    addToLevel(companyId, warehouseId, product, quantity)
    adjustmentsOf(companyId).movements.push({
      id: crypto.randomUUID(), productId, before: total, kind: quantity.startsWith('-') ? 'TRANSFER_OUT' : 'TRANSFER_IN', quantity, stockAfter: total,
      documentId: id, documentNumber: number, occurredAt: new Date().toISOString(), reason: null, notes: null, warehouseId, missing: null, lots: [],
    })
  },
  lose: (companyId, warehouseId, lines, reason) => {
    const outcome = adjustStock(companyId, crypto.randomUUID(), {
      reason: 'LOSS', notes: reason, warehouseId, lines: lines.flatMap(({ productId, quantity, serials = [] }) => {
        if (serials.length > 0) return serials.map((lot) => ({ productId, lot, expectedStock: '1', countedStock: '0' }))
        const expectedStock = stockOfTransfers.available(companyId, warehouseId, productId)
        return { productId, expectedStock, countedStock: subtractQuantities(expectedStock, quantity) }
      }),
    })
    return 'result' in outcome ? outcome.result.number : ''
  },
}

export function stockStatusOf(currentStock: string, minStock: string | null | undefined): StockStatus {
  if (compareQuantities(currentStock, '0') <= 0) return 'OUT_OF_STOCK'
  const difference = compareQuantities(currentStock, minStock ?? '0')
  return difference < 0 ? 'LOW' : difference === 0 ? 'AT_MINIMUM' : 'AVAILABLE'
}

// === Sample data ===

export const PRODUCTS_SEED_EXTRA = 25
const SEED_BASE_TIME = Date.UTC(2026, 0, 5, 14)
const DAY_MS = 86_400_000

type SeedRow = Pick<StoredProduct, 'type' | 'name' | 'cost' | 'price'> & Partial<StoredProduct> & { category?: SystemCategoryCode }

const CATEGORIES_BY_TYPE = {
  PRODUCT: ['OFFICE_SUPPLIES', 'TECHNOLOGY', 'MERCHANDISE', 'FOOD_AND_BEVERAGES', 'OTHER'],
  SERVICE: ['CONSULTING', 'MAINTENANCE', 'PROFESSIONAL_SERVICES', 'OTHER'],
} as const satisfies Readonly<Record<ProductType, readonly SystemCategoryCode[]>>

/** Rows of `data/ejemplos.js` with the costs and stock of `pages/productos.js`. */
const MOCKUP_ROWS: readonly SeedRow[] = [
  { type: 'SERVICE', name: 'Consultoría administrativa', category: 'CONSULTING', cost: '8000.00', price: '18500.00' },
  { type: 'SERVICE', name: 'Implementación de procesos', category: 'CONSULTING', unit: 'PROJECT', cost: '16000.00', price: '32000.00' },
  { type: 'SERVICE', name: 'Licencia SaniGest mensual', category: 'PROFESSIONAL_SERVICES', unit: 'MONTH', cost: '1200.00', price: '3250.00' },
  { type: 'PRODUCT', name: 'Papel bond A4', category: 'OFFICE_SUPPLIES', unit: 'PACKAGE', cost: '250.00', price: '350.00', currentStock: '120', minStock: '20' },
  { type: 'PRODUCT', name: 'Cartucho de tinta', category: 'TECHNOLOGY', cost: '850.00', price: '1250.00', currentStock: '3', minStock: '5' },
  { type: 'PRODUCT', name: 'Computadora portátil', category: 'TECHNOLOGY', cost: '32000.00', price: '42000.00', currentStock: '0', minStock: '2' },
]
const PRODUCT_NAMES = ['Archivador', 'Monitor', 'Mochila', 'Café molido', 'Silla']
const SERVICE_NAMES = ['Asesoría fiscal', 'Mantenimiento de equipos', 'Capacitación', 'Soporte remoto']
const VARIANTS = ['esencial', 'estándar', 'profesional', 'premium', 'integral']

function extraRow(count: number): SeedRow {
  const common: Pick<StoredProduct, 'cost' | 'price' | 'taxRate' | 'taxExempt' | 'status'> = {
    cost: `${(count + 1) * 135}.${String((count * 25) % 100).padStart(2, '0')}`,
    // One out of every nine is sold below cost.
    price: `${(count + 1) * (count % 9 === 8 ? 120 : 210)}.00`,
    taxRate: TAX_RATES[count % TAX_RATES.length], taxExempt: count % TAX_RATES.length === 2,
    status: count % 7 === 6 ? 'INACTIVE' : 'ACTIVE',
  }
  if (count % 4 === 3) {
    const index = Math.floor(count / 4)
    return {
      ...common, type: 'SERVICE', name: `${SERVICE_NAMES[index % SERVICE_NAMES.length]} ${VARIANTS[index % VARIANTS.length]}`,
      category: CATEGORIES_BY_TYPE.SERVICE[index % 4], unit: unitsOf('SERVICE')[index % 5],
    }
  }
  const product: SeedRow = {
    ...common, type: 'PRODUCT',
    name: `${PRODUCT_NAMES[count % PRODUCT_NAMES.length]} ${VARIANTS[Math.floor(count / PRODUCT_NAMES.length) % VARIANTS.length]}`,
    category: count % 10 === 9 ? undefined : CATEGORIES_BY_TYPE.PRODUCT[count % 5], unit: unitsOf('PRODUCT')[count % 7],
    barcode: count % 2 === 0 ? `746000000${1000 + count}` : undefined,
  }
  // Available, at the minimum, low, out of stock and untracked, in turns.
  const currentStock = [String(40 + count), '10', '4.5', '0', undefined][count % 5]
  if (currentStock === undefined) return product
  const limits = count % 2 === 0 ? { maxStock: '200', location: `Pasillo ${1 + (count % 4)}` } : {}
  return { ...product, currentStock, minStock: '10', ...limits }
}

const skuOf = (type: ProductType, number: number) => `${type === 'PRODUCT' ? 'PRO' : 'SER'}-${String(number).padStart(3, '0')}`

function seedStore(companyId: number): StoredProduct[] {
  const rows = [...MOCKUP_ROWS, ...Array.from({ length: PRODUCTS_SEED_EXTRA }, (_, count) => extraRow(count))]
  return rows.map(({ category, ...row }, index) => {
    const at = new Date(SEED_BASE_TIME + index * DAY_MS).toISOString()
    return {
      unit: unitsOf(row.type)[0], taxRate: '18.00', status: 'ACTIVE', availableForSale: true, availableForPurchase: true,
      ...row, categoryId: category && mockCategoryId(companyId, category),
      id: `00000000-0000-4000-a000-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`,
      sku: skuOf(row.type, index + 1), trackInventory: row.currentStock !== undefined, currentStock: row.currentStock ?? null,
      version: 0, createdAt: at, updatedAt: at,
    }
  })
}

function productsOf(companyId: number): StoredProduct[] {
  let rows = store.get(companyId)
  if (!rows) {
    rows = seedStore(companyId)
    store.set(companyId, rows)
  }
  return rows
}

/** For other mocks (purchases, invoices): the item of the simulated data with that id, if it exists. */
/** Id of the item with that code, without case. */
export const findMockProductBySku = (companyId: number, sku: string): string | undefined =>
  productsOf(companyId).find((product) => product.sku.toLowerCase() === sku.toLowerCase())?.id

export function findMockProduct(companyId: number, id: string): Pick<StoredProduct, 'warrantyMonths' | 'name' | 'type' | 'status' | 'cost' | 'price' | 'taxRate' | 'taxExempt' | 'unit' | 'currentStock' | 'tracking' | 'sku' | 'categoryId' | 'parentId' | 'units'> | null {
  const product = productsOf(companyId).find((product) => product.id === id)
  return product
    ? { name: product.name, type: product.type, status: product.status, cost: product.cost, price: product.price, taxRate: product.taxRate,
        taxExempt: product.taxExempt, unit: product.unit, units: product.units,
        currentStock: product.currentStock, tracking: product.tracking, sku: product.sku, categoryId: product.categoryId, parentId: product.parentId,
        warrantyMonths: product.warrantyMonths }
    : null
}

/** Gives an item other units (tests). */
export function setMockUnits(companyId: number, id: string, units: NonNullable<CreateProductRequest['units']>): void {
  store.set(companyId, productsOf(companyId).map((product) => (product.id === id ? { ...product, units } : product)))
}

/** What a document stores of the unit of a line; `null` if the item is not sold, or bought, in it. Without `unit`, the item's own. */
export function findMockUnit(companyId: number, productId: string, unit: string | undefined, use: 'forSale' | 'forPurchase'):
  { unit: ProductUnit | undefined; unitFactor: string } | null {
  const product = findMockProduct(companyId, productId)
  if (!unit || unit === product?.unit) return { unit: product?.unit, unitFactor: OWN_UNIT_FACTOR }
  const other = product?.units?.find((conversion) => conversion.unit === unit && conversion[use])
  return other ? { unit: other.unit, unitFactor: other.factor } : null
}

/** Empties the memory (between tests). */
export function resetProductsMock(): void {
  store.clear()
  adjustments.clear()
  warehouses.clear()
  levels.clear()
  lots.clear()
  resetSerialsMock()
  resetProductCategoriesMock()
  resetPriceListsMock()
  resetStockTransfersMock()
}

// === Derived responses ===

function toDetail(companyId: number, product: StoredProduct): ProductDetail {
  return {
    id: product.id, companyId, type: product.type, name: product.name, sku: product.sku, categoryId: product.categoryId ?? null, brandId: product.brandId ?? null, barcode: product.barcode ?? null,
    unit: product.unit, units: (product.units ?? []).map((other) => ({ ...other, barcode: other.barcode ?? null })), description: product.description ?? null, cost: product.cost, price: product.price, taxRate: product.taxRate, taxExempt: product.taxExempt === true,
    trackInventory: product.trackInventory, tracking: product.tracking ?? 'NONE', warrantyMonths: product.warrantyMonths ?? null, minStock: product.minStock ?? null, maxStock: product.maxStock ?? null, location: product.location ?? null,
    mainSupplierId: product.mainSupplierId ?? null, mainSupplierName: null, status: product.status,
    availableForSale: product.availableForSale, availableForPurchase: product.availableForPurchase,
    ...calculatePricing(product),
    currentStock: product.currentStock, inTransit: product.currentStock === null ? null : inTransitOf(companyId, product.id),
    stockStatus: product.currentStock === null ? null : stockStatusOf(product.currentStock, product.minStock),
    stockValue: product.currentStock === null ? null : calculateStockValue(product.currentStock, product.cost),
    parentId: product.parentId ?? null, attributes: product.attributes ?? [], hasVariants: isParent(product),
    version: product.version, createdBy: MOCK_CREATED_BY, createdAt: product.createdAt, updatedAt: product.updatedAt,
  }
}

const barcodesOf = ({ barcode, units = [] }: { barcode?: string | null; units?: readonly { barcode?: string | null }[] }): string[] =>
  [barcode, ...units.map((unit) => unit.barcode)].filter((code) => code != null)

/** Errors of the barcodes that another item already has. */
function takenBarcodes(others: readonly StoredProduct[], request: Pick<CreateProductRequest, 'barcode' | 'units'>): string[] {
  const taken = new Set(others.flatMap(barcodesOf).map((code) => code.toLowerCase()))
  const isTakenCode = (code: string | undefined) => code !== undefined && taken.has(code.toLowerCase())
  return [
    ...(isTakenCode(request.barcode) ? [`barcode: ${server('barcodeTaken')}`] : []),
    ...(request.units ?? []).flatMap(({ barcode }, index) => (isTakenCode(barcode) ? [`units[${index}].barcode: ${server('barcodeTaken')}`] : [])),
  ]
}

const toListItem = (productDetail: ProductDetail, variantCount: number): ProductListItem => ({
  id: productDetail.id, sku: productDetail.sku, name: productDetail.name, type: productDetail.type, categoryId: productDetail.categoryId, brandId: productDetail.brandId, cost: productDetail.cost, price: productDetail.price,
  minStock: productDetail.minStock, currentStock: productDetail.currentStock, stockStatus: productDetail.stockStatus, status: productDetail.status,
  parentId: productDetail.parentId, attributes: productDetail.attributes, variantCount, unit: productDetail.unit, units: productDetail.units,
})

function summaryOf(all: readonly ProductDetail[]): ProductSummary {
  const rows = all.filter((row) => !row.hasVariants)
  const products = rows.filter((row) => row.type === 'PRODUCT').length
  // Like the mockup's indicator (`stock <= minimo`): being at the minimum also counts.
  const lowOrOutOfStock = rows.filter((row) => row.stockStatus !== null && row.stockStatus !== 'AVAILABLE').length
  return { total: rows.length, products, services: rows.length - products, lowOrOutOfStock }
}

function matchesSearch(productDetail: ProductDetail, searchText: string): boolean {
  const text = normalizeText(searchText)
  return [productDetail.name, productDetail.sku, ...barcodesOf(productDetail), ...classificationTexts(productDetail.companyId, productDetail)].some((value) => value != null && normalizeText(value).includes(text))
}

/** Like `ProductSpecifications`: a variant only comes for what its parent does not have. */
function isGrouped(product: ProductDetail, all: readonly ProductDetail[], searchText: string | undefined): boolean {
  if (product.parentId === null) return true
  const parent = all.find((row) => row.id === product.parentId)
  return Boolean(searchText) && parent !== undefined && !matchesSearch(parent, searchText as string)
}

// === Variants ===

/** The errors that only the server can find; the form already checks the rest. */
function createVariants(companyId: number, parent: StoredProduct, body: CreateVariantsRequest): string[] {
  const products = productsOf(companyId)
  const existing = products.filter((product) => product.parentId === parent.id)
  if (!isParent(parent) && movementsOf(companyId, parent).length > 0) return [`productId: ${server('variantParentInUse')}`]
  const used = new Set(existing.map((variant) => combinationKey(valuesOf({ attributes: variant.attributes ?? [] }))))
  const errors = body.variants.flatMap(({ values, sku }, index) => [
    ...(used.has(combinationKey(values)) ? [`variants[${index}].values: ${server('variantExists')}`] : []),
    ...(sku !== undefined && isTaken(products, sku) ? [`variants[${index}].sku: ${server('skuTaken')}`] : []),
  ])
  if (errors.length > 0) return errors
  const now = new Date().toISOString()
  let number = 0
  const nextVariantSku = () => {
    let sku
    do sku = `${parent.sku}-${String(++number).padStart(2, '0')}`
    while (isTaken(products, sku))
    return sku
  }
  const created = body.variants.map(({ values, initialStock = '0', ...own }): StoredProduct => ({
    ...parent, sku: nextVariantSku(), barcode: undefined, units: parent.units?.map((unit) => ({ ...unit, barcode: undefined })), ...own, id: crypto.randomUUID(), name: `${parent.name} - ${describeValues(values)}`, parentId: parent.id,
    attributes: body.attributes.map(({ name }, index) => ({ name, values: [values[index]] })), trackInventory: body.trackInventory, tracking: body.tracking,
    minStock: body.minStock, maxStock: undefined, location: undefined, currentStock: body.trackInventory ? initialStock : null, status: 'ACTIVE',
    availableForSale: true, availableForPurchase: true, version: 0, createdAt: now, updatedAt: now,
  }))
  store.set(companyId, [...products.map((product) => (product !== parent ? product : {
    ...parent, attributes: body.attributes, trackInventory: false, tracking: undefined, minStock: undefined, maxStock: undefined, location: undefined,
    currentStock: null, availableForSale: false, availableForPurchase: false, version: parent.version + 1, updatedAt: now,
  })), ...created])
  return []
}

// === Validation ===

/** Errors `field: message` (one per field) or the normalized body. `current` is the item being edited. */
export function validateProduct(
  companyId: number, raw: unknown, current?: { categoryId?: string; brandId?: string; type: ProductType; currentStock: string | null; tracking?: ProductDetail['tracking'] },
): { errors: string[] } | { request: CreateProductRequest } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { errors: ['body: Debe ser un objeto JSON'] }
  const body = raw as Record<string, unknown>
  const errors = new Map<string, string>()
  const addProblem = (field: string, message: string) => { if (!errors.has(field)) errors.set(field, message) }

  const allowed = new Set<string>([...TEXT, ...BOOLEANS, OPTIONAL_BOOLEAN, 'tracking', 'warrantyMonths', 'units'])
  // The stock is only set on creation.
  if (current) for (const key of ['initialStock', 'warehouseId']) allowed.delete(key)
  for (const key of Object.keys(body)) if (!allowed.has(key)) addProblem(key, 'campo no permitido')
  for (const key of REQUIRED_FIELDS) if (body[key] === undefined || body[key] === null) addProblem(key, 'Es obligatorio')
  for (const key of TEXT) if (body[key] !== undefined && typeof body[key] !== 'string') addProblem(key, 'Debe ser texto')
  for (const key of [...BOOLEANS, OPTIONAL_BOOLEAN]) if (body[key] !== undefined && typeof body[key] !== 'boolean') addProblem(key, 'Debe ser verdadero o falso')

  const input = Object.fromEntries([
    ...TEXT.map((key) => [key, typeof body[key] === 'string' ? body[key] : '']),
    ...BOOLEANS.map((key) => [key, body[key] === true]),
  ]) as ProductFormInput
  input.units = (Array.isArray(body.units) ? body.units as NonNullable<CreateProductRequest['units']> : []).map((unit) => ({ ...unit, barcode: unit.barcode ?? '' }))
  // Without it, the creation uses NONE and the edit keeps the one it had.
  input.tracking = TRACKINGS.find((tracking) => tracking === body.tracking) ?? current?.tracking ?? 'NONE'
  input.warrantyMonths = typeof body.warrantyMonths === 'number' ? String(body.warrantyMonths) : ''
  if (body.warrantyMonths !== undefined && input.tracking !== 'SERIAL') addProblem('warrantyMonths', server('onlySerialized'))
  if (body.taxExempt === true) {
    if (body.taxRate === '0.00') input.taxRate = EXEMPT
    else addProblem('taxRate', 'Un artículo exento debe tener tasa 0')
  }
  const parsed = productSchema(QUANTITY_MAX_DECIMALS).safeParse(input)
  for (const issue of parsed.error?.issues ?? []) addProblem(toApiPath(issue.path), issue.message)
  for (const [field, message] of classificationProblems(companyId, input.type, input, current)) addProblem(field, message)

  // What the form silently omits, the server rejects.
  if (input.type === 'SERVICE') {
    if (body.barcode !== undefined) addProblem('barcode', ONLY_PRODUCT)
    if (input.units.length > 0) addProblem('units', ONLY_PRODUCT)
    if (input.trackInventory) addProblem('trackInventory', ONLY_PRODUCT)
  }
  if (!input.trackInventory) for (const key of TRACKED_FIELDS) if (body[key] !== undefined) addProblem(key, ONLY_TRACKED)
  if (input.tracking === 'LOT' && body.initialStock !== undefined) addProblem('initialStock', LOT_INITIAL_STOCK)
  if (input.tracking === 'SERIAL' && body.initialStock !== undefined) addProblem('initialStock', server('serialInitialStock'))
  if (current) {
    if (input.type !== current.type) addProblem('type', TYPE_LOCKED)
    const hasStock = current.currentStock !== null && compareQuantities(current.currentStock, '0') !== 0
    if (hasStock && !input.trackInventory) addProblem('trackInventory', HAS_STOCK)
    if (hasStock && input.trackInventory && input.tracking !== (current.tracking ?? 'NONE')) addProblem('tracking', LOT_HAS_STOCK)
  }
  if (errors.size > 0 || !parsed.success) return { errors: [...errors].map(([field, message]) => `${field}: ${message}`) }
  return { request: toCreateProductRequest(parsed.data) }
}

/** SKU unique per company, ignoring case. */
const isTaken = (rows: readonly StoredProduct[], sku: string) => rows.some((row) => row.sku.toLowerCase() === sku.toLowerCase())

function nextSku(rows: readonly StoredProduct[], type: ProductType): string {
  let number = rows.length + 1
  while (isTaken(rows, skuOf(type, number))) number++
  return skuOf(type, number)
}

const invalidResponse = (errors: readonly string[]) => respondWith(400, false, 'Error de validación', errors.join('; '))

function enumParam<T extends string>(url: URL, name: string, values: readonly T[], errors: string[]): T | undefined {
  const raw = url.searchParams.get(name)
  const value = values.find((value) => value === raw)
  if (raw !== null && value === undefined) errors.push(`${name}: Valor no permitido. Valores: ${values.join(', ')}`)
  return value
}

export function createProductsHandlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  const collection = `${apiBaseUrl}/companies/:companyId/products`
  const detailsOf = (companyId: number) => productsOf(companyId).map((product) => toDetail(companyId, product))
  const warehousePath = `${apiBaseUrl}/companies/:companyId/warehouses`
  const lotsPath = `${apiBaseUrl}/companies/:companyId/inventory/lots`
  const serialsPath = `${apiBaseUrl}/companies/:companyId/inventory/serials`
  const levelsPath = `${apiBaseUrl}/companies/:companyId/inventory/levels`
  const findRepeatedFields = (companyId: number, body: Partial<Warehouse>, id?: string) => {
    const others = warehousesOf(companyId).filter((warehouse) => warehouse.id !== id)
    return [
      ...(others.some((warehouse) => warehouse.code === body.code) ? ['code: Ya existe un almacén con ese código en la empresa'] : []),
      ...(others.some((warehouse) => warehouse.name !== null && warehouse.name === body.name) ? ['name: Ya existe un almacén con ese nombre en la empresa'] : []),
    ]
  }
  return [
    ...createProductCategoriesHandlers(latencyMs),
    ...createPriceListsHandlers(latencyMs),
    ...createStockTransferHandlers(stockOfTransfers, latencyMs),
    http.get(warehousePath, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      return respondWith(200, true, 'Almacenes obtenidos', [...warehousesOf(companyId)].sort((left, right) => Number(right.isDefault) - Number(left.isDefault)))
    }),
    http.post(warehousePath, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body = await request.json() as { code: string; name: string; address?: string }
      const errors = findRepeatedFields(companyId, body)
      if (errors.length > 0) return invalidResponse(errors)
      const created: Warehouse = {
        id: crypto.randomUUID(), companyId, code: body.code, name: body.name, address: body.address ?? null, active: true, isDefault: false, version: 0,
      }
      warehouses.set(companyId, [...warehousesOf(companyId), created])
      return respondWith(201, true, 'Almacén registrado correctamente', created)
    }),
    http.put(`${warehousePath}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body = await request.json() as Pick<Warehouse, 'code' | 'active' | 'isDefault' | 'version'> & { name?: string; address?: string }
      const current = warehousesOf(companyId).find((warehouse) => warehouse.id === params.id)
      if (!current) return respondWith(404, false, NOT_FOUND, null)
      if (body.version !== current.version) return maskedConflict()
      const errors = findRepeatedFields(companyId, body, current.id)
      const inUse = productsOf(companyId).some((product) => compareQuantities(levelOf(companyId, current.id, product)?.onHand ?? '0', '0') !== 0)
      if (!body.active && inUse) errors.push('active: No se puede desactivar mientras tenga existencias o facturas en proceso')
      if (errors.length > 0) return invalidResponse(errors)
      const updated: Warehouse = {
        ...current, code: body.code, name: body.name ?? null, address: body.address ?? null, active: body.active, isDefault: body.isDefault, version: current.version + 1,
      }
      warehouses.set(companyId, warehousesOf(companyId).map((warehouse) => (warehouse === current ? updated : body.isDefault ? { ...warehouse, isDefault: false } : warehouse)))
      return respondWith(200, true, 'Almacén actualizado correctamente', updated)
    }),
    http.get(levelsPath, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const [warehouseId, productId, searchText = '', status] = ['warehouseId', 'productId', 'query', 'stockStatus'].map((name) => url.searchParams.get(name) ?? undefined)
      const all = url.searchParams.get('allProducts') === 'true'
      const [page, size] = [Number(url.searchParams.get('page') ?? 0), Number(url.searchParams.get('size') ?? 20)]
      const rows = productsOf(companyId).filter((product) => product.currentStock !== null && (!productId || product.id === productId)
        && [product.name, product.sku, product.barcode ?? ''].some((text) => normalizeText(text).includes(normalizeText(searchText))))
        .sort((left, right) => left.name.localeCompare(right.name, 'es'))
        .flatMap((product) => warehousesOf(companyId).filter((warehouse) => !warehouseId || warehouse.id === warehouseId).flatMap((warehouse) => {
          const level = levelOf(companyId, warehouse.id, product) ?? (all && warehouse.active ? NEVER_THERE : undefined)
          return level ? [toLevel(companyId, product, warehouse.id, level)] : []
        }))
        .filter((level) => !status || level.stockStatus === status)
      return respondWith(200, true, 'Existencias obtenidas', {
        items: rows.slice(page * size, (page + 1) * size), page, size, totalElements: rows.length, totalPages: Math.ceil(rows.length / size),
      })
    }),
    http.get(lotsPath, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const [warehouseId, productId, searchText = '', until] = ['warehouseId', 'productId', 'query', 'expiresUntil'].map((name) => url.searchParams.get(name) ?? undefined)
      const [page, size] = [Number(url.searchParams.get('page') ?? 0), Number(url.searchParams.get('size') ?? 20)]
      const rows = productsOf(companyId).filter((product) => product.tracking === 'LOT' && (!productId || product.id === productId)).flatMap((product) => warehousesOf(companyId)
        .filter((warehouse) => !warehouseId || warehouse.id === warehouseId)
        .flatMap((warehouse) => lotsOf(companyId, warehouse.id, product.id).filter((lot) => lot.onHand !== '0').map((lot): StockLot => ({
          productId: product.id, productName: product.name, sku: product.sku, unit: product.unit, warehouseId: warehouse.id, ...lot, reserved: '0', available: lot.onHand, expired: isExpired(lot),
        }))))
        .filter((lot) => [lot.lot ?? '', lot.productName, lot.sku].some((text) => normalizeText(text).includes(normalizeText(searchText))) && (!until || (lot.expiresOn !== null && lot.expiresOn <= until)))
        .sort((left, right) => (left.expiresOn ?? '9999').localeCompare(right.expiresOn ?? '9999') || (left.lot ?? '').localeCompare(right.lot ?? ''))
      return respondWith(200, true, 'Lotes obtenidos', {
        items: rows.slice(page * size, (page + 1) * size), page, size, totalElements: rows.length, totalPages: Math.ceil(rows.length / size),
      })
    }),
    http.get(serialsPath, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const [warehouseId, productId, searchText = ''] = ['warehouseId', 'productId', 'query'].map((name) => url.searchParams.get(name) ?? undefined)
      const errors: string[] = []
      const status = enumParam(url, 'status', SERIAL_STATUSES, errors)
      if (errors.length > 0) return invalidResponse(errors)
      const [page, size] = [Number(url.searchParams.get('page') ?? 0), Number(url.searchParams.get('size') ?? 20)]
      const found = serialsOf(companyId).filter((serial) => (!warehouseId || serial.warehouseId === warehouseId) && (!productId || serial.productId === productId)
        && (!status || serial.status === status) && [serial.serial, serial.productName, serial.sku].some((text) => normalizeText(text).includes(normalizeText(searchText))))
        .sort((left, right) => left.productName.localeCompare(right.productName, 'es') || left.serial.localeCompare(right.serial))
      return respondWith(200, true, 'Números de serie obtenidos', {
        items: found.slice(page * size, (page + 1) * size), page, size, totalElements: found.length, totalPages: Math.ceil(found.length / size),
      })
    }),
    http.put(`${levelsPath}/:productId/:warehouseId`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body = await request.json() as { minStock: string; maxStock?: string; location?: string; version: number }
      const product = productsOf(companyId).find((product) => product.id === params.productId)
      if (!product) return respondWith(404, false, NOT_FOUND, null)
      const warehouseId = String(params.warehouseId)
      const level = levelOf(companyId, warehouseId, product) ?? NEVER_THERE
      if (body.version !== level.version) return maskedConflict()
      const saved = { ...level, minStock: body.minStock, maxStock: body.maxStock ?? null, location: body.location ?? null, version: level.version + 1 }
      if (warehouseId === WAREHOUSE_ID) {
        store.set(companyId, productsOf(companyId).map((existing) => (existing === product
          ? { ...existing, minStock: body.minStock, maxStock: body.maxStock, location: body.location, version: saved.version } : existing)))
      } else levels.set(levelKey(companyId, warehouseId, product.id), saved)
      return respondWith(200, true, 'Límites actualizados correctamente', toLevel(companyId, product, warehouseId, saved))
    }),
    http.get(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const errors: string[] = []
      const query = listParams(url, errors)
      const type = enumParam(url, 'type', PRODUCT_TYPES, errors)
      const code = url.searchParams.get('code')?.trim().toLowerCase()
      const stockStatus = enumParam(url, 'stockStatus', STOCK_STATUSES, errors)
      if (errors.length > 0) return invalidResponse(errors)
      const all = detailsOf(companyId)
      const parentId = url.searchParams.get('parentId')
      const variants = enumParam(url, 'variants', ['SELLABLE', 'GROUPED'], errors)
      const matching = all.filter((product) => (!parentId || product.parentId === parentId) && (variants !== 'SELLABLE' || !product.hasVariants)
        && (variants !== 'GROUPED' || parentId !== null || Boolean(code) || stockStatus !== undefined || isGrouped(product, all, query.q)) && (!query.status || product.status === query.status)
        && (!type || product.type === type) && (!stockStatus || product.stockStatus === stockStatus) && (!query.q || matchesSearch(product, query.q))
        && (url.searchParams.get('withoutCost') !== 'true' || (product.currentStock !== null && compareQuantities(product.currentStock, '0') > 0 && product.stockValue === '0.00'))
        && (!code || [...barcodesOf(product), product.sku].some((value) => value.toLowerCase() === code)))
      return respondWith(200, true, 'Artículos obtenidos', pageOf(matching, query, (product) => product.name,
        (product) => toListItem(product, all.filter((row) => row.parentId === product.id).length)))
    }),
    // Before `/:id`: "summary" is not an id.
    http.get(`${collection}/summary`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      return respondWith(200, true, 'Resumen obtenido', summaryOf(detailsOf(companyId)))
    }),
    http.post(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const result = validateProduct(companyId, await request.json().catch(() => null))
      if ('errors' in result) return invalidResponse(result.errors)
      const products = productsOf(companyId)
      const { initialStock, warehouseId = WAREHOUSE_ID, ...input } = result.request
      if (!warehousesOf(companyId).some((warehouse) => warehouse.id === warehouseId && warehouse.active)) return invalidResponse(['warehouseId: El almacén no existe en la empresa'])
      if (input.sku !== undefined && isTaken(products, input.sku)) return maskedConflict()
      const repeated = takenBarcodes(products, input)
      if (repeated.length > 0) return invalidResponse(repeated)
      const now = new Date().toISOString()
      const created: StoredProduct = {
        ...input, sku: input.sku ?? nextSku(products, input.type), id: crypto.randomUUID(),
        currentStock: input.trackInventory ? initialStock ?? '0' : null, version: 0, createdAt: now, updatedAt: now,
      }
      store.set(companyId, [...products, created])
      if (created.currentStock !== null && warehouseId !== WAREHOUSE_ID) {
        levels.set(levelKey(companyId, warehouseId, created.id), {
          onHand: created.currentStock, minStock: input.minStock ?? '0', maxStock: input.maxStock ?? null, location: input.location ?? null, version: 0,
        })
      }
      return respondWith(201, true, 'Artículo registrado correctamente', toDetail(companyId, created))
    }),
    http.post(`${collection}/import`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { rows, validateOnly } = await request.json() as { rows: unknown[]; validateOnly?: boolean }
      const results = rows.map((row) => validateProduct(companyId, row))
      const errors = results.flatMap((row, index) => ('errors' in row ? row.errors.map((error) => `rows[${index}].${error}`) : []))
      if (errors.length > 0) return invalidResponse(errors)
      const products = [...productsOf(companyId)]
      const existingRows: number[] = []
      const now = new Date().toISOString()
      results.forEach((result, index) => {
        if (!('request' in result)) return
        const { initialStock, ...input } = result.request
        const { sku } = input
        if (sku === undefined ? products.some((product) => product.name.toLowerCase() === input.name.toLowerCase()) : isTaken(products, sku)) {
          existingRows.push(index)
          return
        }
        products.push({
          ...input, sku: sku ?? nextSku(products, input.type), id: crypto.randomUUID(),
          currentStock: input.trackInventory ? initialStock ?? '0' : null, version: 0, createdAt: now, updatedAt: now,
        })
      })
      if (!validateOnly) store.set(companyId, products)
      return respondWith(200, true, validateOnly ? 'Archivo comprobado' : 'Importación completada',
        { newCount: rows.length - existingRows.length, existingRows })
    }),
    http.get(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const product = productsOf(companyId).find((product) => product.id === params.id)
      return product ? respondWith(200, true, 'Artículo obtenido', toDetail(companyId, product)) : respondWith(404, false, NOT_FOUND, null)
    }),
    http.post(`${collection}/stock-adjustments`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key) return invalidResponse(['Idempotency-Key: Es obligatorio'])
      const outcome = adjustStock(companyId, key, await request.json() as AdjustStockRequest)
      return 'errors' in outcome ? invalidResponse(outcome.errors) : respondWith(201, true, 'Existencias ajustadas', outcome.result)
    }),
    http.post(`${collection}/:id/variants`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body = await request.json() as CreateVariantsRequest
      const parent = productsOf(companyId).find((product) => product.id === params.id)
      if (!parent) return respondWith(404, false, NOT_FOUND, null)
      if (parent.version !== body.version) return maskedConflict()
      const errors = createVariants(companyId, parent, body)
      if (errors.length > 0) return invalidResponse(errors)
      return respondWith(201, true, 'Variantes registradas', toDetail(companyId, productsOf(companyId).find((product) => product.id === parent.id) as StoredProduct))
    }),
    // Without real purchases or invoices behind it: the movement the product was born with and its adjustments.
    http.get(`${collection}/:id/stock-movements`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const product = productsOf(companyId).find((product) => product.id === params.id)
      if (!product) return respondWith(404, false, NOT_FOUND, null)
      const items = movementsOf(companyId, product).reverse()
      return respondWith(200, true, 'Movimientos obtenidos', {
        items, page: 0, size: 20, totalElements: items.length, totalPages: Math.min(items.length, 1),
      })
    }),
    // At the cost of the record, which a simulated correction changes: here there is no moving average.
    http.get(`${collection}/:id/kardex`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const product = productsOf(companyId).find((product) => product.id === params.id)
      if (!product) return respondWith(404, false, NOT_FOUND, null)
      return respondWith(200, true, 'Kardex obtenido', kardexOf(companyId, product, new URL(request.url).searchParams))
    }),
    http.get(`${collection}/:id/kardex/export`, () => new HttpResponse('Kardex', { headers: { 'Content-Type': 'text/csv;charset=UTF-8' } })),
    http.post(`${apiBaseUrl}/companies/:companyId/inventory/revaluations`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { productId, unitCost, reason } = await request.json() as RevalueStockRequest
      const product = productsOf(companyId).find((product) => product.id === productId)
      if (!product || product.currentStock === null) return invalidResponse(['productId: El producto no existe o no controla existencias'])
      if (product.cost === unitCost) return invalidResponse(['unitCost: Las existencias ya valen eso'])
      const { movements } = adjustmentsOf(companyId)
      const result: StockRevaluation = {
        id: crypto.randomUUID(), number: `REV-${String(movements.filter((movement) => movement.costs).length + 1).padStart(6, '0')}`, productId,
        previousUnitCost: product.cost, unitCost, previousValue: calculateStockValue(product.currentStock, product.cost),
        value: calculateStockValue(product.currentStock, unitCost), createdAt: new Date().toISOString(),
      }
      movements.push({
        id: crypto.randomUUID(), productId, before: product.currentStock, kind: 'REVALUATION', quantity: '0', stockAfter: product.currentStock,
        documentId: result.id, documentNumber: result.number, occurredAt: result.createdAt, reason: null, notes: reason,
        warehouseId: WAREHOUSE_ID, missing: null, lots: [], costs: { from: product.cost, to: unitCost },
      })
      store.set(companyId, productsOf(companyId).map((existing) => (existing === product ? { ...existing, cost: unitCost, version: existing.version + 1 } : existing)))
      return respondWith(201, true, 'Existencias valoradas', result)
    }),
    http.put(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { version, rest, errors } = splitVersion(await request.json().catch(() => null))
      const products = productsOf(companyId)
      const current = products.find((product) => product.id === params.id)
      if (!current) return respondWith(404, false, NOT_FOUND, null)
      const result = validateProduct(companyId, rest, current)
      if ('errors' in result) return invalidResponse([...result.errors, ...errors])
      if (errors.length > 0) return invalidResponse(errors)

      const input = result.request
      const duplicated = input.sku !== undefined && isTaken(products.filter((product) => product !== current), input.sku)
      if (version !== current.version || duplicated) return maskedConflict()
      const repeated = takenBarcodes(products.filter((product) => product !== current), input)
      if (repeated.length > 0) return invalidResponse(repeated)
      // Full replacement: of what was there before only what is not editable stays.
      const updated: StoredProduct = {
        ...input, sku: input.sku ?? nextSku(products, input.type), id: current.id, parentId: current.parentId, attributes: current.attributes,
        currentStock: input.trackInventory ? current.currentStock ?? '0' : null,
        version: current.version + 1, createdAt: current.createdAt, updatedAt: new Date().toISOString(),
      }
      store.set(companyId, products.map((product) => (product === current ? updated : product)))
      return respondWith(200, true, 'Artículo actualizado correctamente', toDetail(companyId, updated))
    }),
  ]
}
