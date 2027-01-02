import { delay, http } from 'msw'
import { toApiPath, toPurchaseRequest } from '@/services/purchases/purchaseMappers'
import { defaultCostType, defaultNature } from '@/services/purchases/costType'
import { receptionSchema } from '@/schemas/receptions'
import { purchaseSchema, registrationIssues, type PurchaseFormValues } from '@/schemas/purchases'
import {
  netTotal, notePreview, supplierNoteSchema,
  type CreateSupplierNoteRequest, type SupplierNote, type SupplierNoteKind, type SupplierNotes,
} from '@/services/purchases/supplierNotes'
import {
  addMoney, calculateExpense, calculateLine, halfOf, subtractMoney, sumAmounts, toCents,
} from '@/services/purchases/purchaseTotals'
import { NO_TAXES, taxesFormValues } from '@/services/purchases/purchaseTaxes'
import {
  type PurchaseTaxes, STATUS_FILTERS, type CreatePurchaseRequest, type ExpenseCategory, type PaymentStatus, type PurchaseDetail,
  type PurchaseLine, type PurchaseReceptions, type Reception, type ReceptionStatus, type CreateReceptionRequest, type PurchaseStatus,
  type PurchaseSummary, type PurchasesTotals,
} from '@/types/purchases'
import { addedTaxesFormValues, NO_ADDED_TAXES, withTaxes } from '@/services/shared-ledger/addedTaxes'
import type { AddedTaxes, PaymentMethod } from '@/types/sharedLedger'
import { PURCHASE_TYPES, type PurchaseType } from '@/types/documents'
import {
  CASH_PAYMENT_FIELDS, ONLY_CASH, type CashPaymentValues,
} from '@/services/shared-ledger/cashPayment'
import { OWN_UNIT_FACTOR, ownUnitQuantity } from '@/services/products/units'
import { translator } from '@/shared/i18n'
import { apiBaseUrl } from '@/shared/config/env'
import { REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate, todayIso } from '@/shared/lib/businessDate'
import { addQuantities, QUANTITY_MAX_DECIMALS, subtractQuantities } from '@/shared/lib/quantity'
import { defaultWarehouseOf, findMockProduct, findMockUnit, moveMockSerials } from './products'
import { alreadyInStock, isInStock, notAvailable, serialsError } from './serials'
import { findMockSupplier, MOCK_CREATED_BY } from './suppliers'
import { mockWithhold, withholdingRatesHandler, withholdingValuesOf } from './withholding'
import {
  companyOf, dateParam, enumParam, normalizeText, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respondWith, splitVersion,
} from './mockSupport'

/**
 * Simulated purchases and expenses backend: for the tests (MSW in Node) and, with VITE_MOCK_PURCHASES, in the
 * browser. It stores the write body of each registered document and derives from it the amounts (with the same rule
 * as the preview), the list and the indicators.
 *
 * The names of suppliers and products come from the supplier and product mocks (their sample data is the same in each
 * company). An id those mocks do not know (e.g. from the real API) is accepted with a generic name.
 * Each company starts with {@link PURCHASES_SEED} registered documents, always the same.
 */

const UNKNOWN_SUPPLIER = 'Proveedor (nombre no disponible)'
const UNKNOWN_PRODUCT = 'Producto (nombre no disponible)'
const NOT_ALLOWED = 'campo no permitido'
const server = translator('server')
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

const COMMON_FIELDS = ['type', 'supplierId', 'documentDate', 'supplierInvoiceNumber', 'receiptType', 'ncf', 'paymentCondition',
  'dueDate', ...CASH_PAYMENT_FIELDS, 'notes', 'status', 'costType', 'servicesAmount']
const FIELDS_BY_TYPE: Readonly<Record<string, readonly string[]>> = {
  PURCHASE: ['lines', 'receptionStatus', 'warehouse', 'warehouseId'],
  ASSET: ['lines', 'assetCategory'],
  EXPENSE: ['expense'],
}
const LINE_FIELDS: Readonly<Record<string, readonly string[]>> = {
  PURCHASE: ['productId', 'unit', 'quantity', 'unitCost', 'discountPercent', 'itbisRate'],
  ASSET: ['description', 'quantity', 'unitCost', 'discountPercent', 'itbisRate'],
}
const NOTE_FIELDS = ['kind', 'ncf', 'noteDate', 'reason', 'goodsAmount', 'servicesAmount', 'itbis', 'taxes', 'returned', 'purchaseVersion', 'warehouseId', ...CASH_PAYMENT_FIELDS]
const EXPENSE_FIELDS = ['category', 'concept', 'amount', 'itbisRate']

type StoredPurchase = {
  id: string
  number: string
  request: CreatePurchaseRequest
  supplierName: string
  /** Name of each purchase line, stored when writing. */
  productNames: (string | null)[]
  /** Unit of each purchase line, with what it held then. */
  units: Pick<PurchaseLine, 'unit' | 'unitFactor'>[]
  /** In the sample data with a partial payment and after a supplier's note. */
  balanceOverride?: string
  /** What the receipts of goods left; without them, the one chosen when registering. */
  receptionStatus?: ReceptionStatus
  receptions?: { key: string; reception: Reception }[]
  notes?: { key: string; note: SupplierNote }[]
  version: number
  createdAt: string
  updatedAt: string
}

type CompanyStore = { rows: StoredPurchase[]; nextNumber: number; idempotency: Map<string, string> }

const store = new Map<number, CompanyStore>()

// === Sample data ===

export const PURCHASES_SEED = 12
const SEED_BASE_TIME = Date.UTC(2026, 10, 3, 14)
const DAY_MS = 86_400_000

const supplierIdOf = (companyId: number, index: number) =>
  `00000000-0000-4000-8000-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`
const productIdOf = (companyId: number, index: number) =>
  `00000000-0000-4000-a000-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`

/** Suppliers 0–2 (the mockup's) and products 3–5 (Papel bond A4, Cartucho de tinta, Computadora portátil). */
function seedRequests(companyId: number): { request: CreatePurchaseRequest; partial?: boolean }[] {
  const supplierIdAt = (index: number) => supplierIdOf(companyId, index)
  const createLine = (product: number, quantity: string, unitCost: string, discountPercent = '0.00', itbisRate = '18.00') =>
    ({ productId: productIdOf(companyId, product), quantity, unitCost, discountPercent, itbisRate })
  const createAssetLine = (description: string, quantity: string, unitCost: string) =>
    ({ description, quantity, unitCost, discountPercent: '0.00', itbisRate: '18.00' })
  const createBase = (index: number, text: number, credit: boolean, status: PurchaseStatus = 'REGISTERED') => {
    const documentDate = new Date(SEED_BASE_TIME + index * 4 * DAY_MS).toISOString().slice(0, 10)
    const due = new Date(SEED_BASE_TIME + (index * 4 + 30) * DAY_MS).toISOString().slice(0, 10)
    return {
      supplierId: supplierIdAt(text), documentDate, receiptType: 'CREDITO_FISCAL' as const,
      ncf: `B01${String(10_000_000 + index * 137).slice(0, 8)}`, supplierInvoiceNumber: `FAC-${2400 + index}`,
      paymentCondition: credit ? 'CREDIT' as const : 'CASH' as const, ...(credit ? { dueDate: due } : {}), status,
    }
  }
  return [
    { request: { ...createBase(0, 0, false), type: 'PURCHASE', receptionStatus: 'COMPLETE', warehouse: 'Almacén principal', lines: [createLine(3, '10', '250.00')] } },
    { request: { ...createBase(1, 2, true), type: 'PURCHASE', receptionStatus: 'PENDING', lines: [createLine(4, '5', '850.00'), createLine(3, '20', '245.00', '5.00')] } },
    { request: { ...createBase(2, 1, false), type: 'EXPENSE', receiptType: 'CONSUMO', expense: { category: 'ELECTRICITY', concept: 'Factura de electricidad de noviembre', amount: '8500.00', itbisRate: '18.00' } } },
    { request: { ...createBase(3, 0, true), type: 'EXPENSE', expense: { category: 'RENT', concept: 'Alquiler del local de diciembre', amount: '35000.00', itbisRate: '0.00' } } },
    { request: { ...createBase(4, 1, true), type: 'ASSET', assetCategory: 'IT_EQUIPMENT', lines: [createAssetLine('Computadora portátil 14"', '2', '32000.00')] }, partial: true },
    { request: { ...createBase(5, 2, false), type: 'ASSET', assetCategory: 'FURNITURE', lines: [createAssetLine('Escritorio ejecutivo', '3', '9500.00'), createAssetLine('Silla ergonómica', '3', '6200.00')] } },
    { request: { ...createBase(6, 1, false), type: 'EXPENSE', expense: { category: 'MAINTENANCE', concept: 'Mantenimiento de aires acondicionados', amount: '4500.00', itbisRate: '18.00' } } },
    { request: { ...createBase(7, 0, false), type: 'PURCHASE', receptionStatus: 'COMPLETE', lines: [createLine(3, '5', '250.00', '10.00')] } },
    { request: { ...createBase(8, 2, true), type: 'EXPENSE', expense: { category: 'TELECOM', concept: 'Plan de internet de la oficina', amount: '3200.00', itbisRate: '18.00' } } },
    { request: { ...createBase(9, 0, true), type: 'PURCHASE', receptionStatus: 'PENDING', lines: [createLine(5, '1', '32000.00')] } },
    { request: { ...createBase(10, 2, false, 'DRAFT'), type: 'PURCHASE', receptionStatus: 'PENDING', lines: [createLine(4, '2', '850.00')] } },
    { request: { ...createBase(11, 1, true, 'DRAFT'), type: 'EXPENSE', expense: { category: 'ADVERTISING', concept: 'Publicidad en redes sociales', amount: '6000.00', itbisRate: '18.00' } } },
  ]
}

const numberOf = (count: number) => `CMP-${String(count).padStart(6, '0')}`

function seedStore(companyId: number): CompanyStore {
  const rows = seedRequests(companyId).map(({ request, partial }, index): StoredPurchase => {
    const at = new Date(SEED_BASE_TIME + index * 4 * DAY_MS).toISOString()
    const stored: StoredPurchase = {
      id: `00000000-0000-4000-b000-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`,
      number: numberOf(index + 1), request, ...namesOf(companyId, request), version: 0, createdAt: at, updatedAt: at,
    }
    return partial ? { ...stored, balanceOverride: halfOf(toDetail(companyId, stored).total) } : stored
  })
  return { rows, nextNumber: rows.length + 1, idempotency: new Map() }
}

function companyStore(companyId: number): CompanyStore {
  let current = store.get(companyId)
  if (!current) {
    current = seedStore(companyId)
    store.set(companyId, current)
  }
  return current
}

/** Empties the memory (between tests). */
export function resetPurchasesMock(): void {
  store.clear()
}

function namesOf(companyId: number, request: CreatePurchaseRequest): Pick<StoredPurchase, 'supplierName' | 'productNames' | 'units'> {
  return {
    supplierName: findMockSupplier(companyId, request.supplierId)?.name ?? UNKNOWN_SUPPLIER,
    productNames: request.type === 'PURCHASE'
      ? request.lines.map((line) => findMockProduct(companyId, line.productId)?.name ?? UNKNOWN_PRODUCT)
      : [],
    units: request.type === 'PURCHASE' ? request.lines.map((line) => {
      const found = findMockUnit(companyId, line.productId, line.unit, 'forPurchase')
      return { unit: found?.unit ?? null, unitFactor: found?.unitFactor ?? OWN_UNIT_FACTOR }
    }) : [],
  }
}

// === Derived responses ===

function toDetail(companyId: number, stored: StoredPurchase): PurchaseDetail {
  const purchase = stored.request
  const lines: PurchaseLine[] = purchase.type === 'EXPENSE' ? [] : purchase.lines.map((input) => ({ ...input, discountPercent: input.discountPercent ?? '0.00' })).map((line, index) => ({
    productId: 'productId' in line ? line.productId : null,
    productName: 'productId' in line ? stored.productNames[index] ?? UNKNOWN_PRODUCT : null,
    description: 'description' in line ? line.description : null,
    unit: stored.units[index]?.unit ?? null, unitFactor: stored.units[index]?.unitFactor ?? OWN_UNIT_FACTOR,
    quantity: line.quantity, unitCost: line.unitCost, discountPercent: line.discountPercent, itbisRate: line.itbisRate,
    ...calculateLine(line),
  }))
  const expenseAmounts = purchase.type === 'EXPENSE' ? calculateExpense(purchase.expense) : null
  const taxes = { ...NO_TAXES, ...purchase.taxes }
  const amounts = withTaxes(expenseAmounts ?? sumAmounts(lines), taxes)
  const net = subtractMoney(amounts.subtotal, amounts.discount)
  const servicesAmount = (purchase.type === 'PURCHASE' ? undefined : purchase.servicesAmount) ?? (purchase.type === 'EXPENSE' ? net : '0.00')
  const registered = purchase.status === 'REGISTERED'
  const { withholding } = mockWithhold(purchase.withholding, { taxId: null, ncf: null, date: purchase.documentDate })
  const balance = !registered ? '0.00' : stored.balanceOverride ?? (purchase.paymentCondition === 'CREDIT' ? amounts.total : '0.00')
  const { credited, debited } = noteTotals(stored)
  let paymentStatus: PaymentStatus | null = null
  if (registered) paymentStatus = balance === '0.00' ? 'PAID' : balance === netTotal({ ...amounts, credited, debited }) ? 'PENDING' : 'PARTIAL'
  return {
    id: stored.id, companyId, number: stored.number, type: purchase.type, status: purchase.status, supplierId: purchase.supplierId, supplierName: stored.supplierName,
    documentDate: purchase.documentDate, supplierInvoiceNumber: purchase.supplierInvoiceNumber ?? null, receiptType: purchase.receiptType,
    ncf: purchase.ncf ?? null, paymentCondition: purchase.paymentCondition, dueDate: purchase.dueDate ?? null, notes: purchase.notes ?? null,
    paymentMethod: purchase.paymentMethod ?? null, paymentAccount: purchase.paymentAccount ?? null, paymentReference: purchase.paymentReference ?? null,
    lines,
    receptionStatus: purchase.type === 'PURCHASE' ? stored.receptionStatus ?? purchase.receptionStatus : null,
    warehouse: purchase.type === 'PURCHASE' ? purchase.warehouse ?? null : null, warehouseId: purchase.type === 'PURCHASE' ? purchase.warehouseId ?? null : null,
    assetCategory: purchase.type === 'ASSET' ? purchase.assetCategory : null,
    expense: purchase.type === 'EXPENSE' && expenseAmounts ? { ...purchase.expense, itbis: expenseAmounts.itbis, total: amounts.total } : null,
    costType: purchase.costType ?? defaultCostType(purchase.type, purchase.type === 'EXPENSE' ? purchase.expense.category : 'OTHER'),
    goodsAmount: subtractMoney(net, servicesAmount), servicesAmount, taxes,
    ...amounts,
    credited, debited, isrWithheld: withholding.isr?.amount ?? '0.00', itbisWithheld: withholding.itbis?.amount ?? '0.00', balance, paymentStatus, version: stored.version,
    createdBy: MOCK_CREATED_BY, createdAt: stored.createdAt, updatedAt: stored.updatedAt,
  }
}

const notesOf = (stored: StoredPurchase) => (stored.notes ?? []).map((note) => note.note)
function noteTotals(stored: StoredPurchase) {
  const sumOf = (kind: SupplierNoteKind) => addMoney(...notesOf(stored).filter((note) => note.kind === kind).map((note) => note.total))
  return { credited: sumOf('CREDIT'), debited: sumOf('DEBIT') }
}

function toNotes(companyId: number, stored: StoredPurchase): SupplierNotes {
  const notes = notesOf(stored)
  const returnedOf = (id: string) => addQuantities('0', ...notes.flatMap((note) => note.returned).filter((line) => line.productId === id).map((line) => line.quantity))
  const returnable = stored.request.type !== 'PURCHASE' ? [] : toReceptions(companyId, stored).products
    .map(({ productId, productName, received }) => ({ productId, productName, quantity: subtractQuantities(received, returnedOf(productId)),
      serials: (stored.receptions ?? []).flatMap((reception) => reception.reception.lines).filter((reception) => reception.productId === productId).flatMap((reception) => reception.serials)
        .filter((serial) => !notes.some((note) => note.returned.some((line) => line.productId === productId && line.serials.includes(serial)))) }))
    .filter((line) => line.quantity !== '0')
  return { purchaseId: stored.id, purchaseVersion: stored.version, notes, returnable }
}

const noteTaxes = (body: { taxes?: unknown }): AddedTaxes => ({ ...NO_ADDED_TAXES, ...body.taxes as Partial<AddedTaxes> | undefined })

/** Errors `field: message` of the body of a supplier's note. */
function validateNote(raw: unknown, purchase: PurchaseDetail, data: SupplierNotes, sameSupplier: readonly SupplierNote[]): string[] {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return ['body: Debe ser un objeto JSON']
  const body = raw as Record<string, unknown>
  const errors = Object.keys(body).filter((key) => !NOTE_FIELDS.includes(key)).map((key) => `${key}: ${NOT_ALLOWED}`)
  if (purchase.status === 'DRAFT') errors.push('purchaseId: Un borrador no admite notas')
  else if (purchase.ncf === null) errors.push('purchaseId: La operación no tiene NCF: no hay comprobante que modificar')
  if (typeof body.purchaseVersion !== 'number') errors.push('purchaseVersion: Es obligatorio')
  const returned = (Array.isArray(body.returned) ? body.returned : []) as { productId: string; quantity: string }[]
  returned.forEach((line, index) => {
    if (body.kind !== 'CREDIT') errors.push('returned: Solo una nota de crédito devuelve mercancía')
    else if (!data.returnable.some((receivedLine) => receivedLine.productId === line.productId)) errors.push(`returned[${index}].productId: El producto no se ha recibido en esta compra`)
  })
  const repeated = sameSupplier.find((note) => note.ncf === body.ncf)
  if (repeated) errors.push(`ncf: Ya está registrado en la nota ${repeated.number}`)
  const textOf = (key: string, fallback = '') => (typeof body[key] === 'string' ? body[key] : fallback)
  const taxes = noteTaxes(body)
  errors.push(...Object.keys(body.taxes ?? {}).filter((key) => !(key in NO_ADDED_TAXES)).map((key) => `taxes.${key}: ${NOT_ALLOWED}`))
  const values = {
    kind: body.kind as SupplierNoteKind, ncf: textOf('ncf'), noteDate: textOf('noteDate'), reason: textOf('reason'),
    goodsAmount: textOf('goodsAmount', '0.00'), servicesAmount: textOf('servicesAmount', '0.00'), itbis: textOf('itbis', '0.00'),
    taxes: addedTaxesFormValues(taxes),
    returned: Object.fromEntries(returned.map((line) => [line.productId, line.quantity])),
    paymentMethod: textOf('paymentMethod', 'CASH') as PaymentMethod, paymentAccount: textOf('paymentAccount'), paymentReference: textOf('paymentReference'), returnedSerials: {},
  }
  const parsed = supplierNoteSchema({ purchase, data, quantityDecimals: QUANTITY_MAX_DECIMALS, today: todayIso() }).safeParse(values)
  for (const { path, message } of parsed.error?.issues ?? []) {
    errors.push(`${path[0] === 'returned' ? `returned[${returned.findIndex((line) => line.productId === path[1])}].quantity` : path.join('.')}: ${message}`)
  }
  if (parsed.success && toCents(notePreview(purchase, { ...parsed.data, taxes }).settled) === 0n) {
    for (const key of CASH_PAYMENT_FIELDS) if (body[key] !== undefined) errors.push(`${key}: No aplica: la nota solo cambia el saldo pendiente`)
  }
  return errors
}

/** Adds up each product's lines, in its own unit, and subtracts what was received, like the backend's `PurchaseReceptions`. */
function toReceptions(companyId: number, stored: StoredPurchase): PurchaseReceptions {
  const detail = toDetail(companyId, stored)
  const receptions = (stored.receptions ?? []).map((reception) => reception.reception)
  const sumOf = (id: string, lines: readonly { productId: string | null; quantity: string; unitFactor?: string }[]) =>
    addQuantities('0', ...lines.filter((line) => line.productId === id).map((line) => ownUnitQuantity(line) ?? '0'))
  const complete = detail.receptionStatus === 'COMPLETE'
  return {
    purchaseId: stored.id, receptionStatus: detail.receptionStatus ?? 'PENDING', purchaseVersion: stored.version, receptions,
    products: [...new Set(detail.lines.map((line) => line.productId ?? ''))].map((productId) => {
      const ordered = sumOf(productId, detail.lines)
      const received = complete ? ordered : sumOf(productId, receptions.flatMap((reception) => reception.lines))
      const productName = detail.lines.find((line) => line.productId === productId)?.productName ?? UNKNOWN_PRODUCT
      return { productId, productName, ordered, received, pending: subtractQuantities(ordered, received) }
    }),
  }
}

/** Errors `field: message` of the body of a receipt of goods. */
function validateReception(companyId: number, raw: unknown, current: PurchaseReceptions): string[] {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return ['body: Debe ser un objeto JSON']
  const body = raw as Record<string, unknown>
  const errors = Object.keys(body).filter((key) => !['receptionDate', 'notes', 'lines', 'purchaseVersion', 'warehouseId'].includes(key)).map((key) => `${key}: ${NOT_ALLOWED}`)
  if (typeof body.purchaseVersion !== 'number') errors.push('purchaseVersion: Es obligatorio')
  const lines = (Array.isArray(body.lines) ? body.lines : []) as { productId?: string; quantity?: string; lot?: string; expiresOn?: string; serials?: string[] }[]
  if (lines.length === 0) return [...errors, 'lines: Debe tener entre 1 y 200 líneas']
  const products = lines.map((line) => current.products.find((product) => product.productId === line.productId))
  products.forEach((product, index) => {
    if (!product) errors.push(`lines[${index}].productId: El producto no está en la compra`)
    else if (lines.findIndex((line) => line.productId === lines[index].productId && line.lot === lines[index].lot) !== index) errors.push(`lines[${index}].productId: El producto está repetido`)
    else if (!/[1-9]/.test(lines[index].quantity ?? '')) errors.push(`lines[${index}].quantity: Debe ser mayor que 0`)
  })
  const controlledBy = (tracking: 'LOT' | 'SERIAL') =>
    new Set(products.flatMap((product) => (product && findMockProduct(companyId, product.productId)?.tracking === tracking ? [product.productId] : [])))
  const byLot = controlledBy('LOT')
  const bySerial = controlledBy('SERIAL')
  lines.forEach(({ productId = '', quantity = '', serials }, index) => {
    const problem = serialsError(serials, quantity, bySerial.has(productId), (serial) => (isInStock(companyId, productId, serial) ? alreadyInStock(serial) : null))
    if (problem) errors.push(`lines[${index}].serials: ${problem}`)
  })
  lines.forEach((line, index) => { if (line.lot && !byLot.has(line.productId ?? '')) errors.push(`lines[${index}].lot: Este producto no se controla por lote`) })
  if (errors.length > 0) return errors
  const parsed = receptionSchema(products.flatMap((product) => product ?? []), QUANTITY_MAX_DECIMALS, todayIso(), { byLot, bySerial }).safeParse({
    receptionDate: String(body.receptionDate ?? ''), notes: body.notes ?? '', lines: lines.map((line) => ({ lot: '', expiresOn: '', serials: [], ...line })),
  })
  return (parsed.error?.issues ?? []).map(({ path, message }) =>
    `${toApiPath(path)}: ${message}`)
}

function toSummary(purchaseDetail: PurchaseDetail): PurchaseSummary {
  const first = purchaseDetail.lines[0]
  return {
    id: purchaseDetail.id, number: purchaseDetail.number, supplierId: purchaseDetail.supplierId, supplierName: purchaseDetail.supplierName, documentDate: purchaseDetail.documentDate,
    type: purchaseDetail.type, total: purchaseDetail.total, credited: purchaseDetail.credited, debited: purchaseDetail.debited, balance: purchaseDetail.balance, paymentStatus: purchaseDetail.paymentStatus, status: purchaseDetail.status,
    concept: purchaseDetail.expense?.concept ?? first?.productName ?? first?.description ?? '',
    lineCount: purchaseDetail.lines.length,
  }
}

function totalsOf(rows: readonly PurchaseDetail[]): PurchasesTotals {
  const registered = rows.filter((detail) => detail.status === 'REGISTERED')
  const sumOf = (list: readonly PurchaseDetail[], pick: (purchaseDetail: PurchaseDetail) => string) => addMoney(...list.map(pick))
  const ofType = (type: PurchaseDetail['type']) => sumOf(registered.filter((purchase) => purchase.type === type), netTotal)
  const total = sumOf(registered, netTotal)
  const outstanding = sumOf(registered, (purchase) => purchase.balance)
  return {
    purchases: ofType('PURCHASE'), expenses: ofType('EXPENSE'), assets: ofType('ASSET'),
    outstanding, paid: subtractMoney(total, outstanding), total,
  }
}

function matchesSearch(purchaseDetail: PurchaseDetail, search: string): boolean {
  const text = normalizeText(search)
  return [purchaseDetail.number, purchaseDetail.supplierName, purchaseDetail.supplierInvoiceNumber, purchaseDetail.expense?.concept, ...purchaseDetail.lines.flatMap((line) => [line.productName, line.description])]
    .some((value) => value != null && normalizeText(value).includes(text))
}

// === Validation ===

/** Errors `field: message` (one per field, paths like `lines[0].quantity`) or the normalized body. */
export function validatePurchase(companyId: number, raw: unknown): { errors: string[] } | { request: CreatePurchaseRequest } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { errors: ['body: Debe ser un objeto JSON'] }
  const body = raw as Record<string, unknown>
  const errors = new Map<string, string>()
  const addProblem = (field: string, message: string) => { if (!errors.has(field)) errors.set(field, message) }
  const type = typeof body.type === 'string' ? body.type : ''

  const allowed = new Set([...COMMON_FIELDS, 'withholding', 'taxes', ...(FIELDS_BY_TYPE[type] ?? [])])
  for (const key of Object.keys(body)) if (!allowed.has(key)) addProblem(key, NOT_ALLOWED)
  if (type === 'PURCHASE' && body.servicesAmount !== undefined) addProblem('servicesAmount', NOT_ALLOWED)
  const textOf = (value: unknown) => (typeof value === 'string' ? value : '')
  for (const key of COMMON_FIELDS) {
    if (body[key] !== undefined && typeof body[key] !== 'string') addProblem(key, 'Debe ser texto')
  }
  if (body.status !== 'DRAFT' && body.status !== 'REGISTERED') addProblem('status', 'Valor no permitido. Valores: DRAFT, REGISTERED')
  if (body.paymentCondition === 'CASH' && body.dueDate !== undefined) addProblem('dueDate', 'Solo aplica con pago a crédito')
  if (body.paymentCondition === 'CREDIT') for (const key of CASH_PAYMENT_FIELDS) if (body[key] !== undefined) addProblem(key, ONLY_CASH)
  if (body.withholding !== undefined && (body.paymentCondition !== 'CASH' || body.status !== 'REGISTERED')) {
    addProblem('withholding', 'Solo al registrar un pago de contado')
  }
  if (body.paymentAccount !== undefined && !UUID.test(textOf(body.paymentAccount))) addProblem('paymentAccount', 'Debe ser un UUID')
  if (body.receiptType === 'OTRO' && body.ncf !== undefined) addProblem('ncf', 'No aplica con este tipo de comprobante')

  const rawLines = Array.isArray(body.lines) ? body.lines : []
  if (body.lines !== undefined && !Array.isArray(body.lines)) addProblem('lines', 'Debe ser una lista')
  rawLines.forEach((line, index) => {
    if (line === null || typeof line !== 'object') return addProblem(`lines[${index}]`, 'Debe ser un objeto')
    for (const key of Object.keys(line)) if (!(LINE_FIELDS[type] ?? []).includes(key)) addProblem(`lines[${index}].${key}`, NOT_ALLOWED)
  })
  rawLines.forEach((line, index) => {
    const { productId, unit } = (line ?? {}) as { productId?: string; unit?: string }
    if (unit && !findMockUnit(companyId, textOf(productId), unit, 'forPurchase')) addProblem(`lines[${index}].unit`, server('unitNotPurchased'))
  })
  const expense = (body.expense && typeof body.expense === 'object' ? body.expense : {}) as Record<string, unknown>
  for (const key of Object.keys(expense)) if (!EXPENSE_FIELDS.includes(key)) addProblem(`expense.${key}`, NOT_ALLOWED)

  const taxes = (body.taxes && typeof body.taxes === 'object' ? body.taxes : {}) as Partial<PurchaseTaxes>
  for (const key of Object.keys(taxes)) if (!(key in NO_TAXES)) addProblem(`taxes.${key}`, NOT_ALLOWED)

  const input = {
    type, supplierId: textOf(body.supplierId), documentDate: textOf(body.documentDate),
    supplierInvoiceNumber: textOf(body.supplierInvoiceNumber), receiptType: textOf(body.receiptType), ncf: textOf(body.ncf),
    paymentCondition: textOf(body.paymentCondition), dueDate: textOf(body.dueDate), notes: textOf(body.notes),
    // A draft may not carry the payment method: the form's schema always has one.
    paymentMethod: (body.paymentMethod === undefined ? 'CASH' : textOf(body.paymentMethod)) as CashPaymentValues['paymentMethod'],
    paymentAccount: textOf(body.paymentAccount), paymentReference: textOf(body.paymentReference),
    ...withholdingValuesOf(body.withholding),
    lines: rawLines.map((line) => {
      const lineBody = (line ?? {}) as Record<string, unknown>
      return {
        productId: textOf(lineBody.productId), ...(lineBody.unit !== undefined && { unit: textOf(lineBody.unit) }), description: textOf(lineBody.description), quantity: textOf(lineBody.quantity),
        unitCost: textOf(lineBody.unitCost), discountPercent: lineBody.discountPercent === undefined ? '0' : textOf(lineBody.discountPercent), itbisRate: textOf(lineBody.itbisRate),
      }
    }),
    receptionStatus: textOf(body.receptionStatus), warehouse: textOf(body.warehouse), warehouseId: textOf(body.warehouseId), assetCategory: textOf(body.assetCategory),
    expense: { category: textOf(expense.category), concept: textOf(expense.concept), amount: textOf(expense.amount), itbisRate: textOf(expense.itbisRate) },
    costType: body.costType === undefined && PURCHASE_TYPES.includes(type as PurchaseType)
      ? defaultCostType(type as PurchaseType, expense.category as ExpenseCategory) : textOf(body.costType),
    nature: body.servicesAmount === undefined ? defaultNature(type as PurchaseType) : 'BOTH',
    servicesAmount: body.servicesAmount === undefined ? '0.00' : textOf(body.servicesAmount),
    // The amounts exactly as they arrive: the form is the one that calculates them according to the chosen use.
    taxes: { ...taxesFormValues({ ...NO_TAXES, ...taxes }), added: true, itbisUse: 'SPLIT' },
  } as unknown as PurchaseFormValues
  const parsed = purchaseSchema(QUANTITY_MAX_DECIMALS).safeParse(input)
  for (const issue of parsed.error?.issues ?? []) addProblem(toApiPath(issue.path) || 'body', issue.message)

  if (parsed.success && body.status === 'REGISTERED') {
    if (body.paymentCondition === 'CASH' && body.paymentMethod === undefined) addProblem('paymentMethod', REQUIRED)
    // A services amount of zero is "all goods": only the form asks for it to be greater than 0.
    for (const { path, message } of registrationIssues(parsed.data, todayIso())) if (path !== 'servicesAmount') addProblem(path.replace(/\.(\d+)/g, '[$1]'), message)
  }

  const supplier = findMockSupplier(companyId, input.supplierId)
  for (const error of mockWithhold(body.withholding as CreatePurchaseRequest['withholding'],
    { taxId: supplier?.taxId ?? null, ncf: input.ncf, date: input.documentDate }).errors) addProblem(error.split(': ')[0], error.split(': ').slice(1).join(': '))
  if (supplier && supplier.status !== 'ACTIVE') addProblem('supplierId', 'El proveedor no está activo')
  if (type === 'PURCHASE') {
    input.lines.forEach((line, index) => {
      const product = findMockProduct(companyId, line.productId)
      if (product && (product.type !== 'PRODUCT' || product.status !== 'ACTIVE')) {
        addProblem(`lines[${index}].productId`, 'Debe ser un producto activo del catálogo')
      }
    })
  }
  if (errors.size > 0 || !parsed.success) return { errors: [...errors].map(([field, message]) => `${field}: ${message}`) }
  const request = toPurchaseRequest(parsed.data, body.status as PurchaseStatus)
  if (body.paymentMethod === undefined) delete request.paymentMethod
  return { request }
}

const isReceivable = (stored: StoredPurchase) => stored.request.status === 'REGISTERED' && stored.request.type === 'PURCHASE'

const invalidResponse = (errors: readonly string[]) => respondWith(400, false, 'Error de validación', errors.join('; '))

export function createPurchasesHandlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  const collection = `${apiBaseUrl}/companies/:companyId/purchases`
  return [
    withholdingRatesHandler(),
    http.get(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const errors: string[] = []
      const search = (url.searchParams.get('search') ?? '').trim()
      if (search.length > 100) errors.push('search: No debe superar 100 caracteres')
      const type = enumParam(url, 'type', PURCHASE_TYPES, errors)
      const status = enumParam(url, 'status', STATUS_FILTERS, errors)
      const sort = enumParam(url, 'sort', ['-documentDate', 'documentDate'] as const, errors) ?? '-documentDate'
      const from = dateParam(url, 'from', errors)
      const to = dateParam(url, 'to', errors)
      if (from && to && isIsoDate(from) && isIsoDate(to) && from > to) errors.push('from: Debe ser anterior o igual a to')
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalidResponse(errors)

      const matching = companyStore(companyId).rows.map((stored) => toDetail(companyId, stored)).filter((purchase) =>
        (!type || purchase.type === type)
        && (!status || (status === 'DRAFT' ? purchase.status === 'DRAFT' : purchase.paymentStatus === status))
        && (!from || purchase.documentDate >= from) && (!to || purchase.documentDate <= to)
        && (!search || matchesSearch(purchase, search)))
      const direction = sort === '-documentDate' ? -1 : 1
      matching.sort((left, right) => direction * left.documentDate.localeCompare(right.documentDate) || right.number.localeCompare(left.number))
      return respondWith(200, true, 'Operaciones obtenidas', {
        items: matching.slice(page * size, (page + 1) * size).map(toSummary),
        page, size, totalElements: matching.length, totalPages: Math.ceil(matching.length / size),
        summary: totalsOf(matching),
      })
    }),
    http.post(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key || !UUID.test(key)) return invalidResponse(['Idempotency-Key: Es obligatorio y debe ser un UUID'])
      const body: unknown = await request.json().catch(() => null)
      // From here on there is no `await`: two requests with the same key cannot interleave.
      const current = companyStore(companyId)
      const repeated = current.idempotency.get(key)
      const previous = repeated && current.rows.find((stored) => stored.id === repeated)
      // The same key returns what was created the first time, without creating another registered document.
      if (previous) return respondWith(201, true, 'Operación registrada correctamente', toDetail(companyId, previous))
      const result = validatePurchase(companyId, body)
      if ('errors' in result) return invalidResponse(result.errors)
      const now = new Date().toISOString()
      const created: StoredPurchase = {
        id: crypto.randomUUID(), number: numberOf(current.nextNumber), request: result.request,
        ...namesOf(companyId, result.request), version: 0, createdAt: now, updatedAt: now,
      }
      current.nextNumber += 1
      current.rows.push(created)
      current.idempotency.set(key, created.id)
      return respondWith(201, true, 'Operación registrada correctamente', toDetail(companyId, created))
    }),
    http.get(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = companyStore(companyId).rows.find((stored) => stored.id === params.id)
      return found ? respondWith(200, true, 'Operación obtenida', toDetail(companyId, found)) : respondWith(404, false, NOT_FOUND, null)
    }),
    http.get(`${collection}/:id/receptions`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = companyStore(companyId).rows.find((stored) => stored.id === params.id && isReceivable(stored))
      return found ? respondWith(200, true, 'Recepciones obtenidas', toReceptions(companyId, found)) : respondWith(404, false, NOT_FOUND, null)
    }),
    http.post(`${collection}/:id/receptions`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key || !UUID.test(key)) return invalidResponse(['Idempotency-Key: Es obligatorio y debe ser un UUID'])
      const body = await request.json().catch(() => null) as CreateReceptionRequest | null
      const current = companyStore(companyId)
      const registeredResponse = (stored: StoredPurchase, reception: Reception) =>
        respondWith(201, true, 'Recepción registrada correctamente', { reception, purchase: toReceptions(companyId, stored) })
      const all = current.rows.flatMap((stored) => (stored.receptions ?? []).map((reception) => ({ s: stored, ...reception })))
      const repeated = all.find((receptionEntry) => receptionEntry.key === key)
      if (repeated) return registeredResponse(repeated.s, repeated.reception)
      const found = current.rows.find((stored) => stored.id === params.id && isReceivable(stored))
      if (!found) return respondWith(404, false, NOT_FOUND, null)
      const before = toReceptions(companyId, found)
      if (before.receptionStatus === 'COMPLETE' || (body && typeof body.purchaseVersion === 'number' && body.purchaseVersion !== found.version)) return maskedConflict()
      const errors = validateReception(companyId, body, before)
      if (errors.length > 0 || !body) return invalidResponse(errors)
      const reception: Reception = {
        id: crypto.randomUUID(), number: `RCP-${String(all.length + 1).padStart(6, '0')}`, receptionDate: body.receptionDate,
        notes: body.notes, createdBy: 'Usuario de prueba', createdAt: new Date().toISOString(), warehouseId: body.warehouseId ?? null,
        lines: body.lines.map((line) => ({ ...line, lot: line.lot ?? null, expiresOn: line.expiresOn ?? null, serials: line.serials ?? [], productName: before.products.find((product) => product.productId === line.productId)?.productName ?? UNKNOWN_PRODUCT })),
      }
      const updated: StoredPurchase = {
        ...found, receptionStatus: 'PARTIAL', receptions: [...found.receptions ?? [], { key, reception }],
        version: found.version + 1, updatedAt: reception.createdAt,
      }
      if (toReceptions(companyId, updated).products.every((product) => product.pending === '0')) updated.receptionStatus = 'COMPLETE'
      current.rows = current.rows.map((stored) => (stored === found ? updated : stored))
      const arrivedAt = reception.warehouseId ?? toDetail(companyId, found).warehouseId ?? defaultWarehouseOf(companyId)
      reception.lines.forEach((line) => moveMockSerials(companyId, line.productId, line.serials, 1, arrivedAt, {
        status: 'IN_STOCK', warehouseId: arrivedAt, purchaseId: found.id, purchaseNumber: toDetail(companyId, found).number,
      }))
      return registeredResponse(updated, reception)
    }),
    http.get(`${collection}/:id/supplier-notes`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = companyStore(companyId).rows.find((stored) => stored.id === params.id)
      return found ? respondWith(200, true, 'Notas del proveedor obtenidas', toNotes(companyId, found)) : respondWith(404, false, NOT_FOUND, null)
    }),
    http.post(`${collection}/:id/supplier-notes`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key || !UUID.test(key)) return invalidResponse(['Idempotency-Key: Es obligatorio y debe ser un UUID'])
      const body = await request.json().catch(() => null) as CreateSupplierNoteRequest | null
      const current = companyStore(companyId)
      const all = current.rows.flatMap((row) => (row.notes ?? []).map((note) => ({ s: row, ...note })))
      const repeated = all.find((noteEntry) => noteEntry.key === key)
      if (repeated) return respondWith(201, true, 'Nota registrada correctamente', repeated.note)
      const found = current.rows.find((row) => row.id === params.id)
      if (!found) return respondWith(404, false, NOT_FOUND, null)
      if (body && typeof body.purchaseVersion === 'number' && body.purchaseVersion !== found.version) return maskedConflict()
      const purchase = toDetail(companyId, found)
      const data = toNotes(companyId, found)
      const errors = validateNote(body, purchase, data, all.filter((noteEntry) => noteEntry.s.request.supplierId === purchase.supplierId).map((noteEntry) => noteEntry.note))
      if (errors.length > 0 || !body) return invalidResponse(errors)
      const returnedFrom = body.warehouseId ?? purchase.warehouseId ?? defaultWarehouseOf(companyId)
      const serialProblems = (body.returned ?? []).flatMap(({ productId, quantity, serials }, index) => {
        const problem = serialsError(serials, quantity, findMockProduct(companyId, productId)?.tracking === 'SERIAL',
          (serial) => (isInStock(companyId, productId, serial, returnedFrom) ? null : notAvailable(serial)))
        return problem ? [`returned[${index}].serials: ${problem}`] : []
      })
      if (serialProblems.length > 0) return invalidResponse(serialProblems)
      const amounts = { kind: body.kind, goodsAmount: body.goodsAmount ?? '0.00', servicesAmount: body.servicesAmount ?? '0.00', itbis: body.itbis ?? '0.00', taxes: noteTaxes(body) }
      const { total, balance, settled } = notePreview(purchase, amounts)
      const note: SupplierNote = {
        id: crypto.randomUUID(), number: `NPR-${String(all.length + 1).padStart(6, '0')}`, ...amounts, ncf: body.ncf, noteDate: body.noteDate,
        reason: body.reason, total, settled, paymentMethod: body.paymentMethod ?? null, paymentAccount: body.paymentAccount ?? null,
        paymentReference: body.paymentReference ?? null, createdBy: 'Usuario de prueba', createdAt: new Date().toISOString(), warehouseId: body.warehouseId ?? null,
        returned: (body.returned ?? []).map((line) => ({ ...line, serials: line.serials ?? [], productName: data.returnable.find((receivedLine) => receivedLine.productId === line.productId)?.productName ?? UNKNOWN_PRODUCT })),
      }
      const updated: StoredPurchase = {
        ...found, notes: [...found.notes ?? [], { key, note }], balanceOverride: balance, version: found.version + 1, updatedAt: note.createdAt,
      }
      current.rows = current.rows.map((row) => (row === found ? updated : row))
      note.returned.forEach((line) => moveMockSerials(companyId, line.productId, line.serials, -1, returnedFrom, { status: 'RETURNED_TO_SUPPLIER' }))
      return respondWith(201, true, 'Nota registrada correctamente', note)
    }),
    http.put(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { version, rest, errors } = splitVersion(await request.json().catch(() => null))
      const current = companyStore(companyId)
      const found = current.rows.find((row) => row.id === params.id)
      if (!found) return respondWith(404, false, NOT_FOUND, null)
      const result = validatePurchase(companyId, rest)
      if ('errors' in result) return invalidResponse([...result.errors, ...errors])
      if (errors.length > 0) return invalidResponse(errors)
      // A registered document is immutable; a draft is only edited with its current version.
      if (found.request.status === 'REGISTERED' || version !== found.version) return maskedConflict()
      const updated: StoredPurchase = {
        ...found, request: result.request, ...namesOf(companyId, result.request),
        version: found.version + 1, updatedAt: new Date().toISOString(),
      }
      current.rows = current.rows.map((row) => (row === found ? updated : row))
      return respondWith(200, true, 'Operación actualizada correctamente', toDetail(companyId, updated))
    }),
  ]
}
