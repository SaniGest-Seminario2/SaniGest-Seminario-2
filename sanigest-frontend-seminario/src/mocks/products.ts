import { delay, http, HttpResponse } from 'msw'
import {
  ADJUSTMENT_REASONS, countedProblem, needsDifference, NOTES_REQUIRED, stockDifference, type AdjustStockRequest, type StockAdjustment,
} from '@/features/inventory/model/adjustments'
import { toCreateProductRequest } from '@/features/products/model/mappers'
import { calculatePricing, calculateStockValue } from '@/features/products/model/pricing'
import { productSchema, type ProductFormInput } from '@/features/products/model/schemas'
import {
  categoriesOf, PRODUCT_CATEGORY_LABELS, PRODUCT_TYPES, STOCK_STATUSES, EXEMPT, TRACKINGS, unitsOf, type CreateProductRequest,
  type ProductDetail, type ProductListItem, type ProductSummary, type ProductType, type StockStatus,
} from '@/features/products/model/types'
import { TAX_RATES } from '@/shared/types/documents'
import type {
  KardexEntry, KardexPage, StockMovement, RevalueStockRequest, StockRevaluation,
} from '@/features/inventory/model/stockMovements'
import type { StockLevel, StockLot, StockSerial } from '@/features/inventory/api/inventoryApi'
import type { Warehouse } from '@/features/warehouses/api/warehousesApi'
import { SERIAL_STATUSES } from '@/features/inventory/model/serials'
import { apiBaseUrl } from '@/shared/config/env'
import { translator } from '@/shared/i18n'
import { todayIso } from '@/shared/lib/businessDate'
import { subtractMoney } from '@/shared/lib/decimal'
import { addQuantities, compareQuantities, normalizeQuantity, QUANTITY_MAX_DECIMALS, subtractQuantities } from '@/shared/lib/quantity'
import {
  companyOf, fold, listParams, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, pageOf, respond, splitVersion,
} from './support'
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

const TEXT = ['type', 'name', 'sku', 'category', 'barcode', 'unit', 'description', 'cost', 'price', 'taxRate',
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
}

const store = new Map<number, StoredProduct[]>()
/** Adjustments per company: the result by idempotency key and its movements, from oldest to most recent. */
type Adjustments = { byKey: Map<string, StockAdjustment>; movements: (StockMovement & { productId: string; before: string; costs?: { from: string; to: string } })[] }
const adjustments = new Map<number, Adjustments>()

function adjustmentsOf(companyId: number): Adjustments {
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
  .flatMap((w) => levels.get(levelKey(companyId, w.id, productId)) ?? [])

function levelOf(companyId: number, warehouseId: string, p: StoredProduct): StoredLevel | undefined {
  if (warehouseId !== WAREHOUSE_ID) return levels.get(levelKey(companyId, warehouseId, p.id))
  return {
    onHand: subtractQuantities(p.currentStock ?? '0', addQuantities(inTransitOf(companyId, p.id), ...othersOf(companyId, p.id).map((l) => l.onHand))),
    minStock: p.minStock ?? '0', maxStock: p.maxStock ?? null, location: p.location ?? null, version: p.version,
  }
}
const NEVER_THERE: StoredLevel = { onHand: '0', minStock: null, maxStock: null, location: null, version: 0 }

function toLevel(companyId: number, p: StoredProduct, warehouseId: string, l: StoredLevel): StockLevel {
  const expired = addQuantities('0', ...lotsOf(companyId, warehouseId, p.id).filter(isExpired).map((lot) => lot.onHand))
  return {
    productId: p.id, productName: p.name, sku: p.sku, unit: p.unit, tracking: p.tracking ?? 'NONE', warehouseId, reserved: '0', expired,
    available: subtractQuantities(l.onHand, expired), ...l,
    stockStatus: stockStatusOf(l.onHand, l.minStock),
  }
}

/** Applies an adjustment with the server's rules; the errors use the contract's paths. */
/** From oldest to most recent: the one the product was born with, its adjustments and its corrections of value. */
function movementsOf(companyId: number, product: StoredProduct): Adjustments['movements'] {
  const later = adjustmentsOf(companyId).movements.filter((m) => m.productId === product.id)
  const stock = later[0]?.before ?? product.currentStock
  const initial: Adjustments['movements'] = stock === null || compareQuantities(stock, '0') === 0 ? [] : [{
    id: product.id, productId: product.id, before: '0', kind: 'INITIAL', quantity: stock, stockAfter: stock, documentId: null,
    documentNumber: null, occurredAt: product.createdAt, reason: null, notes: null, warehouseId: WAREHOUSE_ID, missing: null, lots: [],
  }]
  return [...initial, ...later]
}

function kardexOf(companyId: number, product: StoredProduct, query: URLSearchParams): KardexPage {
  const movements = movementsOf(companyId, product)
  let cost = movements.find((m) => m.costs)?.costs?.from ?? product.cost
  let balance = { quantity: '0', value: '0.00' as string | null }
  const entries = movements.map((m): KardexEntry => {
    const before = balance.value as string
    cost = m.costs?.to ?? cost
    balance = { quantity: m.stockAfter, value: calculateStockValue(m.stockAfter, cost) }
    return {
      id: m.id, date: m.occurredAt.slice(0, 10), kind: m.kind, documentId: m.documentId, documentNumber: m.documentNumber, partId: null,
      partNumber: null, warehouseId: m.warehouseId, quantity: m.quantity, missing: null, unitCost: cost,
      value: subtractMoney(balance.value as string, before), costDifference: null, balance, notes: m.notes,
    }
  })
  const from = query.get('from') ?? ''
  const to = query.get('to') ?? '9999-12-31'
  const items = entries.filter((e) => e.date >= from && e.date <= to && (!query.get('kind') || e.kind === query.get('kind')))
  const none = { quantity: '0', value: '0.00' }
  return {
    items, page: 0, size: 20, totalElements: items.length, totalPages: Math.min(items.length, 1),
    opening: entries.findLast((e) => e.date < from)?.balance ?? none, closing: entries.findLast((e) => e.date <= to)?.balance ?? none,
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
  body.lines.forEach((line, i) => {
    const product = products.find((p) => p.id === line.productId)
    const byLot = product?.tracking === 'LOT'
    const bySerial = product?.tracking === 'SERIAL'
    if (bySerial) {
      if (!line.lot) errors.push(`lines[${i}].lot: ${server('serialRequired')}`)
      else if (!['0', '1'].includes(line.countedStock)) errors.push(`lines[${i}].countedStock: ${server('serialOneUnit')}`)
      else if (line.countedStock === '1' && isInStock(companyId, product.id, line.lot) && !isInStock(companyId, product.id, line.lot, warehouseId)) {
        errors.push(`lines[${i}].lot: ${server('serialInStock')}`)
      }
    }
    const lot = byLot ? lotsOf(companyId, warehouseId, product.id).find((l) => l.lot === (line.lot ?? null)) : undefined
    if (byLot && !line.lot && compareQuantities(line.countedStock, line.expectedStock) > 0) errors.push(`lines[${i}].lot: Indica el lote`)
    if (!byLot && !bySerial && line.lot) errors.push(`lines[${i}].lot: Este producto no se controla por lote`)
    if (byLot && body.reason === 'EXPIRED' && !(lot && isExpired(lot))) errors.push(`lines[${i}].lot: Este lote no está vencido`)
    const stock = !product || product.currentStock === null ? null
      : byLot ? lot?.onHand ?? '0' : bySerial ? String(Number(isInStock(companyId, product.id, line.lot ?? '', warehouseId))) : (levelOf(companyId, warehouseId, product) ?? NEVER_THERE).onHand
    const problem = stock === null ? 'El producto no existe o no controla existencias'
      : compareQuantities(stock, line.expectedStock) !== 0 ? `Las existencias cambiaron a ${stock} mientras contabas; vuelve a contar`
        : countedProblem(line.countedStock, stock, body.reason, QUANTITY_MAX_DECIMALS)
    if (problem) errors.push(`lines[${i}].countedStock: ${problem}`)
  })
  if (errors.length > 0) return { errors }

  const createdAt = new Date().toISOString()
  for (const { productId, lot = null, expiresOn, countedStock } of body.lines) {
    if (products.find((p) => p.id === productId)?.tracking !== 'LOT') continue
    const others = lotsOf(companyId, warehouseId, productId).filter((l) => l.lot !== lot)
    const before = lotsOf(companyId, warehouseId, productId).find((l) => l.lot === lot)
    lots.set(levelKey(companyId, warehouseId, productId), [
      ...others, { lot, expiresOn: expiresOn ?? before?.expiresOn ?? null, onHand: normalizeQuantity(countedStock) as string },
    ])
  }
  const changed = body.lines.filter((l) => compareQuantities(l.countedStock, l.expectedStock) !== 0)
  const result: StockAdjustment = {
    id: crypto.randomUUID(), number: `AJU-${String(current.byKey.size + 1).padStart(6, '0')}`,
    countedProducts: new Set(body.lines.map((l) => l.productId)).size, changedProducts: new Set(changed.map((l) => l.productId)).size, createdAt,
  }
  current.byKey.set(key, result)
  for (const { productId, lot = null, expectedStock, countedStock } of changed) {
    const counted = normalizeQuantity(countedStock) as string
    const product = productsOf(companyId).find((p) => p.id === productId) as StoredProduct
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
        lot, expiresOn: lotsOf(companyId, warehouseId, productId).find((l) => l.lot === lot)?.expiresOn ?? null, quantity: stockDifference(counted, expectedStock),
      }],
    })
    store.set(companyId, productsOf(companyId).map((p) => (p.id === productId
      ? { ...p, currentStock: stockAfter, version: p.version + 1, updatedAt: createdAt } : p)))
  }
  return { result }
}

const serializedProduct = (p: StoredProduct) => ({ productId: p.id, productName: p.name, sku: p.sku })

/** Units with a serial number that enter or leave with a purchase or an invoice. The other products of those mocks do not move stock. */
export function moveMockSerials(companyId: number, productId: string, serials: readonly string[], sign: 1 | -1, warehouseId: string, changes: Partial<StockSerial>): void {
  const product = productsOf(companyId).find((p) => p.id === productId)
  if (!product || serials.length === 0) return
  saveSerials(companyId, serializedProduct(product), serials, changes)
  const count = String(serials.length)
  addToLevel(companyId, warehouseId, product, sign === 1 ? count : `-${count}`)
  const currentStock = sign === 1 ? addQuantities(product.currentStock ?? '0', count) : subtractQuantities(product.currentStock ?? '0', count)
  store.set(companyId, productsOf(companyId).map((p) => (p.id === productId ? { ...p, currentStock, version: p.version + 1 } : p)))
}
export const defaultWarehouseOf = (companyId: number) => (warehousesOf(companyId).find((w) => w.isDefault) as Warehouse).id

/** Adds to what a warehouse has. What the first one has is calculated. */
function addToLevel(companyId: number, warehouseId: string, product: StoredProduct, quantity: string): void {
  if (warehouseId === WAREHOUSE_ID) return
  const level = levelOf(companyId, warehouseId, product) ?? NEVER_THERE
  const onHand = quantity.startsWith('-') ? subtractQuantities(level.onHand, quantity.slice(1)) : addQuantities(level.onHand, quantity)
  levels.set(levelKey(companyId, warehouseId, product.id), { ...level, onHand })
}

const trackedProduct = (companyId: number, id: string) => productsOf(companyId).find((p) => p.id === id && p.currentStock !== null)

const stockOfTransfers: StockOfTransfers = {
  product: (companyId, id) => {
    const p = trackedProduct(companyId, id)
    return p ? { productName: p.name, sku: p.sku, unit: p.unit } : null
  },
  serials: (companyId, productId) => {
    const product = trackedProduct(companyId, productId) as StoredProduct
    if (product.tracking !== 'SERIAL') return null
    return {
      isIn: (warehouseId, serial) => isInStock(companyId, productId, serial, warehouseId),
      place: (serials, warehouseId) => saveSerials(companyId, serializedProduct(product), serials, { status: 'IN_STOCK', warehouseId }),
    }
  },
  isActive: (companyId, id) => warehousesOf(companyId).some((w) => w.id === id && w.active),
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

type SeedRow = Pick<StoredProduct, 'type' | 'name' | 'cost' | 'price'> & Partial<StoredProduct>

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

function extraRow(n: number): SeedRow {
  const common: Pick<StoredProduct, 'cost' | 'price' | 'taxRate' | 'taxExempt' | 'status'> = {
    cost: `${(n + 1) * 135}.${String((n * 25) % 100).padStart(2, '0')}`,
    // One out of every nine is sold below cost.
    price: `${(n + 1) * (n % 9 === 8 ? 120 : 210)}.00`,
    taxRate: TAX_RATES[n % TAX_RATES.length], taxExempt: n % TAX_RATES.length === 2,
    status: n % 7 === 6 ? 'INACTIVE' : 'ACTIVE',
  }
  if (n % 4 === 3) {
    const i = Math.floor(n / 4)
    return {
      ...common, type: 'SERVICE', name: `${SERVICE_NAMES[i % SERVICE_NAMES.length]} ${VARIANTS[i % VARIANTS.length]}`,
      category: categoriesOf('SERVICE')[i % 4], unit: unitsOf('SERVICE')[i % 5],
    }
  }
  const product: SeedRow = {
    ...common, type: 'PRODUCT',
    name: `${PRODUCT_NAMES[n % PRODUCT_NAMES.length]} ${VARIANTS[Math.floor(n / PRODUCT_NAMES.length) % VARIANTS.length]}`,
    category: n % 10 === 9 ? undefined : categoriesOf('PRODUCT')[n % 5], unit: unitsOf('PRODUCT')[n % 7],
    barcode: n % 2 === 0 ? `746000000${1000 + n}` : undefined,
  }
  // Available, at the minimum, low, out of stock and untracked, in turns.
  const currentStock = [String(40 + n), '10', '4.5', '0', undefined][n % 5]
  if (currentStock === undefined) return product
  const limits = n % 2 === 0 ? { maxStock: '200', location: `Pasillo ${1 + (n % 4)}` } : {}
  return { ...product, currentStock, minStock: '10', ...limits }
}

const skuOf = (type: ProductType, number: number) => `${type === 'PRODUCT' ? 'PRO' : 'SER'}-${String(number).padStart(3, '0')}`

function seed(companyId: number): StoredProduct[] {
  const rows = [...MOCKUP_ROWS, ...Array.from({ length: PRODUCTS_SEED_EXTRA }, (_, n) => extraRow(n))]
  return rows.map((row, i) => {
    const at = new Date(SEED_BASE_TIME + i * DAY_MS).toISOString()
    return {
      unit: unitsOf(row.type)[0], taxRate: '18.00', status: 'ACTIVE', availableForSale: true, availableForPurchase: true,
      ...row,
      id: `00000000-0000-4000-a000-${String(companyId).padStart(4, '0')}${String(i).padStart(8, '0')}`,
      sku: skuOf(row.type, i + 1), trackInventory: row.currentStock !== undefined, currentStock: row.currentStock ?? null,
      version: 0, createdAt: at, updatedAt: at,
    }
  })
}

function productsOf(companyId: number): StoredProduct[] {
  let rows = store.get(companyId)
  if (!rows) {
    rows = seed(companyId)
    store.set(companyId, rows)
  }
  return rows
}

/** For other mocks (purchases, invoices): the item of the simulated data with that id, if it exists. */
export function findMockProduct(companyId: number, id: string): Pick<StoredProduct, 'warrantyMonths' | 'name' | 'type' | 'status' | 'cost' | 'price' | 'taxRate' | 'taxExempt' | 'unit' | 'currentStock' | 'tracking'> | null {
  const product = productsOf(companyId).find((p) => p.id === id)
  return product
    ? { name: product.name, type: product.type, status: product.status, cost: product.cost, price: product.price, taxRate: product.taxRate,
        taxExempt: product.taxExempt, unit: product.unit,
        currentStock: product.currentStock, tracking: product.tracking,
        warrantyMonths: product.warrantyMonths }
    : null
}

/** Empties the memory (between tests). */
export function resetProductsMock(): void {
  store.clear()
  adjustments.clear()
  warehouses.clear()
  levels.clear()
  lots.clear()
  resetSerialsMock()
  resetStockTransfersMock()
}

// === Derived responses ===

function toDetail(companyId: number, p: StoredProduct): ProductDetail {
  return {
    id: p.id, companyId, type: p.type, name: p.name, sku: p.sku, category: p.category ?? null, barcode: p.barcode ?? null,
    unit: p.unit, description: p.description ?? null, cost: p.cost, price: p.price, taxRate: p.taxRate, taxExempt: p.taxExempt === true,
    trackInventory: p.trackInventory, tracking: p.tracking ?? 'NONE', warrantyMonths: p.warrantyMonths ?? null, minStock: p.minStock ?? null, maxStock: p.maxStock ?? null, location: p.location ?? null,
    mainSupplierId: p.mainSupplierId ?? null, mainSupplierName: null, status: p.status,
    availableForSale: p.availableForSale, availableForPurchase: p.availableForPurchase,
    ...calculatePricing(p),
    currentStock: p.currentStock, inTransit: p.currentStock === null ? null : inTransitOf(companyId, p.id),
    stockStatus: p.currentStock === null ? null : stockStatusOf(p.currentStock, p.minStock),
    stockValue: p.currentStock === null ? null : calculateStockValue(p.currentStock, p.cost),
    version: p.version, createdBy: MOCK_CREATED_BY, createdAt: p.createdAt, updatedAt: p.updatedAt,
  }
}

const toListItem = (p: ProductDetail): ProductListItem => ({
  id: p.id, sku: p.sku, name: p.name, type: p.type, category: p.category, cost: p.cost, price: p.price,
  minStock: p.minStock, currentStock: p.currentStock, stockStatus: p.stockStatus, status: p.status,
})

function summaryOf(rows: readonly ProductDetail[]): ProductSummary {
  const products = rows.filter((p) => p.type === 'PRODUCT').length
  // Like the mockup's indicator (`stock <= minimo`): being at the minimum also counts.
  const lowOrOutOfStock = rows.filter((p) => p.stockStatus !== null && p.stockStatus !== 'AVAILABLE').length
  return { total: rows.length, products, services: rows.length - products, lowOrOutOfStock }
}

function matches(p: ProductDetail, q: string): boolean {
  const text = fold(q)
  return [p.name, p.sku, p.barcode, p.category && PRODUCT_CATEGORY_LABELS[p.category]].some((v) => v != null && fold(v).includes(text))
}

// === Validation ===

/** Errors `field: message` (one per field) or the normalized body. `current` is the item being edited. */
export function validateProduct(
  raw: unknown, current?: { type: ProductType; currentStock: string | null; tracking?: ProductDetail['tracking'] },
): { errors: string[] } | { request: CreateProductRequest } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { errors: ['body: Debe ser un objeto JSON'] }
  const body = raw as Record<string, unknown>
  const errors = new Map<string, string>()
  const add = (field: string, message: string) => { if (!errors.has(field)) errors.set(field, message) }

  const allowed = new Set<string>([...TEXT, ...BOOLEANS, OPTIONAL_BOOLEAN, 'tracking', 'warrantyMonths'])
  // The stock is only set on creation.
  if (current) for (const key of ['initialStock', 'warehouseId']) allowed.delete(key)
  for (const key of Object.keys(body)) if (!allowed.has(key)) add(key, 'campo no permitido')
  for (const key of REQUIRED_FIELDS) if (body[key] === undefined || body[key] === null) add(key, 'Es obligatorio')
  for (const key of TEXT) if (body[key] !== undefined && typeof body[key] !== 'string') add(key, 'Debe ser texto')
  for (const key of [...BOOLEANS, OPTIONAL_BOOLEAN]) if (body[key] !== undefined && typeof body[key] !== 'boolean') add(key, 'Debe ser verdadero o falso')

  const input = Object.fromEntries([
    ...TEXT.map((key) => [key, typeof body[key] === 'string' ? body[key] : '']),
    ...BOOLEANS.map((key) => [key, body[key] === true]),
  ]) as ProductFormInput
  // Without it, the creation uses NONE and the edit keeps the one it had.
  input.tracking = TRACKINGS.find((tracking) => tracking === body.tracking) ?? current?.tracking ?? 'NONE'
  input.warrantyMonths = typeof body.warrantyMonths === 'number' ? String(body.warrantyMonths) : ''
  if (body.warrantyMonths !== undefined && input.tracking !== 'SERIAL') add('warrantyMonths', server('onlySerialized'))
  if (body.taxExempt === true) {
    if (body.taxRate === '0.00') input.taxRate = EXEMPT
    else add('taxRate', 'Un artículo exento debe tener tasa 0')
  }
  const parsed = productSchema(QUANTITY_MAX_DECIMALS).safeParse(input)
  for (const issue of parsed.error?.issues ?? []) add(String(issue.path[0]), issue.message)

  // What the form silently omits, the server rejects.
  if (input.type === 'SERVICE') {
    if (body.barcode !== undefined) add('barcode', ONLY_PRODUCT)
    if (input.trackInventory) add('trackInventory', ONLY_PRODUCT)
  }
  if (!input.trackInventory) for (const key of TRACKED_FIELDS) if (body[key] !== undefined) add(key, ONLY_TRACKED)
  if (input.tracking === 'LOT' && body.initialStock !== undefined) add('initialStock', LOT_INITIAL_STOCK)
  if (input.tracking === 'SERIAL' && body.initialStock !== undefined) add('initialStock', server('serialInitialStock'))
  if (current) {
    if (input.type !== current.type) add('type', TYPE_LOCKED)
    const hasStock = current.currentStock !== null && compareQuantities(current.currentStock, '0') !== 0
    if (hasStock && !input.trackInventory) add('trackInventory', HAS_STOCK)
    if (hasStock && input.trackInventory && input.tracking !== (current.tracking ?? 'NONE')) add('tracking', LOT_HAS_STOCK)
  }
  if (errors.size > 0 || !parsed.success) return { errors: [...errors].map(([field, message]) => `${field}: ${message}`) }
  return { request: toCreateProductRequest(parsed.data) }
}

/** SKU unique per company, ignoring case. */
const isTaken = (rows: readonly StoredProduct[], sku: string) => rows.some((p) => p.sku.toLowerCase() === sku.toLowerCase())

function nextSku(rows: readonly StoredProduct[], type: ProductType): string {
  let number = rows.length + 1
  while (isTaken(rows, skuOf(type, number))) number++
  return skuOf(type, number)
}

const invalid = (errors: readonly string[]) => respond(400, false, 'Error de validación', errors.join('; '))

function enumParam<T extends string>(url: URL, name: string, values: readonly T[], errors: string[]): T | undefined {
  const raw = url.searchParams.get(name)
  const value = values.find((v) => v === raw)
  if (raw !== null && value === undefined) errors.push(`${name}: Valor no permitido. Valores: ${values.join(', ')}`)
  return value
}

export function createProductsHandlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  const collection = `${apiBaseUrl}/companies/:companyId/products`
  const detailsOf = (companyId: number) => productsOf(companyId).map((p) => toDetail(companyId, p))
  const warehousePath = `${apiBaseUrl}/companies/:companyId/warehouses`
  const lotsPath = `${apiBaseUrl}/companies/:companyId/inventory/lots`
  const serialsPath = `${apiBaseUrl}/companies/:companyId/inventory/serials`
  const levelsPath = `${apiBaseUrl}/companies/:companyId/inventory/levels`
  const repeated = (companyId: number, body: Partial<Warehouse>, id?: string) => {
    const others = warehousesOf(companyId).filter((w) => w.id !== id)
    return [
      ...(others.some((w) => w.code === body.code) ? ['code: Ya existe un almacén con ese código en la empresa'] : []),
      ...(others.some((w) => w.name !== null && w.name === body.name) ? ['name: Ya existe un almacén con ese nombre en la empresa'] : []),
    ]
  }
  return [
    ...createStockTransferHandlers(stockOfTransfers, latencyMs),
    http.get(warehousePath, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      return respond(200, true, 'Almacenes obtenidos', [...warehousesOf(companyId)].sort((a, b) => Number(b.isDefault) - Number(a.isDefault)))
    }),
    http.post(warehousePath, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body = await request.json() as { code: string; name: string; address?: string }
      const errors = repeated(companyId, body)
      if (errors.length > 0) return invalid(errors)
      const created: Warehouse = {
        id: crypto.randomUUID(), companyId, code: body.code, name: body.name, address: body.address ?? null, active: true, isDefault: false, version: 0,
      }
      warehouses.set(companyId, [...warehousesOf(companyId), created])
      return respond(201, true, 'Almacén registrado correctamente', created)
    }),
    http.put(`${warehousePath}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body = await request.json() as Pick<Warehouse, 'code' | 'active' | 'isDefault' | 'version'> & { name?: string; address?: string }
      const current = warehousesOf(companyId).find((w) => w.id === params.id)
      if (!current) return respond(404, false, NOT_FOUND, null)
      if (body.version !== current.version) return maskedConflict()
      const errors = repeated(companyId, body, current.id)
      const inUse = productsOf(companyId).some((p) => compareQuantities(levelOf(companyId, current.id, p)?.onHand ?? '0', '0') !== 0)
      if (!body.active && inUse) errors.push('active: No se puede desactivar mientras tenga existencias o facturas en proceso')
      if (errors.length > 0) return invalid(errors)
      const updated: Warehouse = {
        ...current, code: body.code, name: body.name ?? null, address: body.address ?? null, active: body.active, isDefault: body.isDefault, version: current.version + 1,
      }
      warehouses.set(companyId, warehousesOf(companyId).map((w) => (w === current ? updated : body.isDefault ? { ...w, isDefault: false } : w)))
      return respond(200, true, 'Almacén actualizado correctamente', updated)
    }),
    http.get(levelsPath, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const [warehouseId, productId, q = '', status] = ['warehouseId', 'productId', 'query', 'stockStatus'].map((name) => url.searchParams.get(name) ?? undefined)
      const all = url.searchParams.get('allProducts') === 'true'
      const [page, size] = [Number(url.searchParams.get('page') ?? 0), Number(url.searchParams.get('size') ?? 20)]
      const rows = productsOf(companyId).filter((p) => p.currentStock !== null && (!productId || p.id === productId)
        && [p.name, p.sku, p.barcode ?? ''].some((text) => fold(text).includes(fold(q))))
        .sort((a, b) => a.name.localeCompare(b.name, 'es'))
        .flatMap((p) => warehousesOf(companyId).filter((w) => !warehouseId || w.id === warehouseId).flatMap((w) => {
          const level = levelOf(companyId, w.id, p) ?? (all && w.active ? NEVER_THERE : undefined)
          return level ? [toLevel(companyId, p, w.id, level)] : []
        }))
        .filter((l) => !status || l.stockStatus === status)
      return respond(200, true, 'Existencias obtenidas', {
        items: rows.slice(page * size, (page + 1) * size), page, size, totalElements: rows.length, totalPages: Math.ceil(rows.length / size),
      })
    }),
    http.get(lotsPath, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const [warehouseId, productId, q = '', until] = ['warehouseId', 'productId', 'query', 'expiresUntil'].map((name) => url.searchParams.get(name) ?? undefined)
      const [page, size] = [Number(url.searchParams.get('page') ?? 0), Number(url.searchParams.get('size') ?? 20)]
      const rows = productsOf(companyId).filter((p) => p.tracking === 'LOT' && (!productId || p.id === productId)).flatMap((p) => warehousesOf(companyId)
        .filter((w) => !warehouseId || w.id === warehouseId)
        .flatMap((w) => lotsOf(companyId, w.id, p.id).filter((l) => l.onHand !== '0').map((l): StockLot => ({
          productId: p.id, productName: p.name, sku: p.sku, unit: p.unit, warehouseId: w.id, ...l, reserved: '0', available: l.onHand, expired: isExpired(l),
        }))))
        .filter((l) => [l.lot ?? '', l.productName, l.sku].some((text) => fold(text).includes(fold(q))) && (!until || (l.expiresOn !== null && l.expiresOn <= until)))
        .sort((a, b) => (a.expiresOn ?? '9999').localeCompare(b.expiresOn ?? '9999') || (a.lot ?? '').localeCompare(b.lot ?? ''))
      return respond(200, true, 'Lotes obtenidos', {
        items: rows.slice(page * size, (page + 1) * size), page, size, totalElements: rows.length, totalPages: Math.ceil(rows.length / size),
      })
    }),
    http.get(serialsPath, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const [warehouseId, productId, q = ''] = ['warehouseId', 'productId', 'query'].map((name) => url.searchParams.get(name) ?? undefined)
      const errors: string[] = []
      const status = enumParam(url, 'status', SERIAL_STATUSES, errors)
      if (errors.length > 0) return invalid(errors)
      const [page, size] = [Number(url.searchParams.get('page') ?? 0), Number(url.searchParams.get('size') ?? 20)]
      const found = serialsOf(companyId).filter((s) => (!warehouseId || s.warehouseId === warehouseId) && (!productId || s.productId === productId)
        && (!status || s.status === status) && [s.serial, s.productName, s.sku].some((text) => fold(text).includes(fold(q))))
        .sort((a, b) => a.productName.localeCompare(b.productName, 'es') || a.serial.localeCompare(b.serial))
      return respond(200, true, 'Números de serie obtenidos', {
        items: found.slice(page * size, (page + 1) * size), page, size, totalElements: found.length, totalPages: Math.ceil(found.length / size),
      })
    }),
    http.put(`${levelsPath}/:productId/:warehouseId`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body = await request.json() as { minStock: string; maxStock?: string; location?: string; version: number }
      const product = productsOf(companyId).find((p) => p.id === params.productId)
      if (!product) return respond(404, false, NOT_FOUND, null)
      const warehouseId = String(params.warehouseId)
      const level = levelOf(companyId, warehouseId, product) ?? NEVER_THERE
      if (body.version !== level.version) return maskedConflict()
      const saved = { ...level, minStock: body.minStock, maxStock: body.maxStock ?? null, location: body.location ?? null, version: level.version + 1 }
      if (warehouseId === WAREHOUSE_ID) {
        store.set(companyId, productsOf(companyId).map((p) => (p === product
          ? { ...p, minStock: body.minStock, maxStock: body.maxStock, location: body.location, version: saved.version } : p)))
      } else levels.set(levelKey(companyId, warehouseId, product.id), saved)
      return respond(200, true, 'Límites actualizados correctamente', toLevel(companyId, product, warehouseId, saved))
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
      if (errors.length > 0) return invalid(errors)
      const matching = detailsOf(companyId).filter((p) => (!query.status || p.status === query.status)
        && (!type || p.type === type) && (!stockStatus || p.stockStatus === stockStatus) && (!query.q || matches(p, query.q))
        && (url.searchParams.get('withoutCost') !== 'true' || (p.currentStock !== null && compareQuantities(p.currentStock, '0') > 0 && p.stockValue === '0.00'))
        && (!code || [p.barcode, p.sku].some((v) => v?.toLowerCase() === code)))
      return respond(200, true, 'Artículos obtenidos', pageOf(matching, query, (p) => p.name, toListItem))
    }),
    // Before `/:id`: "summary" is not an id.
    http.get(`${collection}/summary`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      return respond(200, true, 'Resumen obtenido', summaryOf(detailsOf(companyId)))
    }),
    http.post(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const result = validateProduct(await request.json().catch(() => null))
      if ('errors' in result) return invalid(result.errors)
      const products = productsOf(companyId)
      const { initialStock, warehouseId = WAREHOUSE_ID, ...input } = result.request
      if (!warehousesOf(companyId).some((w) => w.id === warehouseId && w.active)) return invalid(['warehouseId: El almacén no existe en la empresa'])
      if (input.sku !== undefined && isTaken(products, input.sku)) return maskedConflict()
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
      return respond(201, true, 'Artículo registrado correctamente', toDetail(companyId, created))
    }),
    http.post(`${collection}/import`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { rows, validateOnly } = await request.json() as { rows: unknown[]; validateOnly?: boolean }
      const results = rows.map((row) => validateProduct(row))
      const errors = results.flatMap((r, i) => ('errors' in r ? r.errors.map((error) => `rows[${i}].${error}`) : []))
      if (errors.length > 0) return invalid(errors)
      const products = [...productsOf(companyId)]
      const existingRows: number[] = []
      const now = new Date().toISOString()
      results.forEach((result, i) => {
        if (!('request' in result)) return
        const { initialStock, ...input } = result.request
        const { sku } = input
        if (sku === undefined ? products.some((p) => p.name.toLowerCase() === input.name.toLowerCase()) : isTaken(products, sku)) {
          existingRows.push(i)
          return
        }
        products.push({
          ...input, sku: sku ?? nextSku(products, input.type), id: crypto.randomUUID(),
          currentStock: input.trackInventory ? initialStock ?? '0' : null, version: 0, createdAt: now, updatedAt: now,
        })
      })
      if (!validateOnly) store.set(companyId, products)
      return respond(200, true, validateOnly ? 'Archivo comprobado' : 'Importación completada',
        { newCount: rows.length - existingRows.length, existingRows })
    }),
    http.get(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const product = productsOf(companyId).find((p) => p.id === params.id)
      return product ? respond(200, true, 'Artículo obtenido', toDetail(companyId, product)) : respond(404, false, NOT_FOUND, null)
    }),
    http.post(`${collection}/stock-adjustments`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key) return invalid(['Idempotency-Key: Es obligatorio'])
      const outcome = adjustStock(companyId, key, await request.json() as AdjustStockRequest)
      return 'errors' in outcome ? invalid(outcome.errors) : respond(201, true, 'Existencias ajustadas', outcome.result)
    }),
    // Without real purchases or invoices behind it: the movement the product was born with and its adjustments.
    http.get(`${collection}/:id/stock-movements`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const product = productsOf(companyId).find((p) => p.id === params.id)
      if (!product) return respond(404, false, NOT_FOUND, null)
      const items = movementsOf(companyId, product).reverse()
      return respond(200, true, 'Movimientos obtenidos', {
        items, page: 0, size: 20, totalElements: items.length, totalPages: Math.min(items.length, 1),
      })
    }),
    // At the cost of the record, which a simulated correction changes: here there is no moving average.
    http.get(`${collection}/:id/kardex`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const product = productsOf(companyId).find((p) => p.id === params.id)
      if (!product) return respond(404, false, NOT_FOUND, null)
      return respond(200, true, 'Kardex obtenido', kardexOf(companyId, product, new URL(request.url).searchParams))
    }),
    http.get(`${collection}/:id/kardex/export`, () => new HttpResponse('Kardex', { headers: { 'Content-Type': 'text/csv;charset=UTF-8' } })),
    http.post(`${apiBaseUrl}/companies/:companyId/inventory/revaluations`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { productId, unitCost, reason } = await request.json() as RevalueStockRequest
      const product = productsOf(companyId).find((p) => p.id === productId)
      if (!product || product.currentStock === null) return invalid(['productId: El producto no existe o no controla existencias'])
      if (product.cost === unitCost) return invalid(['unitCost: Las existencias ya valen eso'])
      const { movements } = adjustmentsOf(companyId)
      const result: StockRevaluation = {
        id: crypto.randomUUID(), number: `REV-${String(movements.filter((m) => m.costs).length + 1).padStart(6, '0')}`, productId,
        previousUnitCost: product.cost, unitCost, previousValue: calculateStockValue(product.currentStock, product.cost),
        value: calculateStockValue(product.currentStock, unitCost), createdAt: new Date().toISOString(),
      }
      movements.push({
        id: crypto.randomUUID(), productId, before: product.currentStock, kind: 'REVALUATION', quantity: '0', stockAfter: product.currentStock,
        documentId: result.id, documentNumber: result.number, occurredAt: result.createdAt, reason: null, notes: reason,
        warehouseId: WAREHOUSE_ID, missing: null, lots: [], costs: { from: product.cost, to: unitCost },
      })
      store.set(companyId, productsOf(companyId).map((p) => (p === product ? { ...p, cost: unitCost, version: p.version + 1 } : p)))
      return respond(201, true, 'Existencias valoradas', result)
    }),
    http.put(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { version, rest, errors } = splitVersion(await request.json().catch(() => null))
      const products = productsOf(companyId)
      const current = products.find((p) => p.id === params.id)
      if (!current) return respond(404, false, NOT_FOUND, null)
      const result = validateProduct(rest, current)
      if ('errors' in result) return invalid([...result.errors, ...errors])
      if (errors.length > 0) return invalid(errors)

      const input = result.request
      const duplicated = input.sku !== undefined && isTaken(products.filter((p) => p !== current), input.sku)
      if (version !== current.version || duplicated) return maskedConflict()
      // Full replacement: of what was there before only what is not editable stays.
      const updated: StoredProduct = {
        ...input, sku: input.sku ?? nextSku(products, input.type), id: current.id,
        currentStock: input.trackInventory ? current.currentStock ?? '0' : null,
        version: current.version + 1, createdAt: current.createdAt, updatedAt: new Date().toISOString(),
      }
      store.set(companyId, products.map((p) => (p === current ? updated : p)))
      return respond(200, true, 'Artículo actualizado correctamente', toDetail(companyId, updated))
    }),
  ]
}
