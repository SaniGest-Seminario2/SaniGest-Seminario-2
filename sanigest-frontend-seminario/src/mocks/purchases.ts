import { delay, http } from 'msw'
import { toApiPath, toPurchaseRequest } from '@/features/purchases/model/mappers'
import { defaultCostType, defaultNature } from '@/features/purchases/model/costType'
import { receptionSchema } from '@/features/purchases/model/receptionSchema'
import { purchaseSchema, registrationIssues, type PurchaseFormValues } from '@/features/purchases/model/schemas'
import {
  netTotal, notePreview, supplierNoteSchema,
  type CreateSupplierNoteRequest, type SupplierNote, type SupplierNoteKind, type SupplierNotes,
} from '@/features/purchases/model/supplierNotes'
import {
  addMoney, calculateExpense, calculateLine, halfOf, subtractMoney, sumAmounts, toCents,
} from '@/features/purchases/model/totals'
import { NO_TAXES, taxesFormValues, type PurchaseTaxes } from '@/features/purchases/model/taxes'
import { addedTaxesFormValues, NO_ADDED_TAXES, withTaxes, type AddedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import { PURCHASE_TYPES, type PurchaseType } from '@/shared/types/documents'
import {
  STATUS_FILTERS, type CreatePurchaseRequest, type ExpenseCategory, type PaymentStatus, type PurchaseDetail, type PurchaseLine,
  type PurchaseReceptions, type Reception, type ReceptionStatus, type CreateReceptionRequest, type PurchaseStatus, type PurchaseSummary,
  type PurchasesTotals,
} from '@/features/purchases/model/types'
import {
  CASH_PAYMENT_FIELDS, ONLY_CASH, type CashPaymentValues,
} from '@/features/shared-ledger/model/cashPayment'
import type { PaymentMethod } from '@/features/shared-ledger/model/types'
import { apiBaseUrl } from '@/shared/config/env'
import { REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/hooks/useListQueryParams'
import { todayIso } from '@/shared/lib/businessDate'
import { addQuantities, normalizeQuantity, QUANTITY_MAX_DECIMALS, subtractQuantities } from '@/shared/lib/quantity'
import { defaultWarehouseOf, findMockProduct, moveMockSerials } from './products'
import { alreadyInStock, isInStock, notAvailable, serialsError } from './serials'
import { findMockSupplier, MOCK_CREATED_BY } from './suppliers'
import { mockWithhold, withholdingRatesHandler, withholdingValuesOf } from './withholding'
import {
  companyOf, dateParam, enumParam, fold, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respond, splitVersion,
} from './support'

/**
 * Simulated purchases and expenses backend, faithful to the proposed contract
 * (src/features/purchases/api/contract.md): for the tests (MSW in Node) and, with VITE_MOCK_PURCHASES, in the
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
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

const COMMON_FIELDS = ['type', 'supplierId', 'documentDate', 'supplierInvoiceNumber', 'receiptType', 'ncf', 'paymentCondition',
  'dueDate', ...CASH_PAYMENT_FIELDS, 'notes', 'status', 'costType', 'servicesAmount']
const FIELDS_BY_TYPE: Readonly<Record<string, readonly string[]>> = {
  PURCHASE: ['lines', 'receptionStatus', 'warehouse', 'warehouseId'],
  ASSET: ['lines', 'assetCategory'],
  EXPENSE: ['expense'],
}
const LINE_FIELDS: Readonly<Record<string, readonly string[]>> = {
  PURCHASE: ['productId', 'quantity', 'unitCost', 'discountPercent', 'itbisRate'],
  ASSET: ['description', 'quantity', 'unitCost', 'discountPercent', 'itbisRate'],
}
const NOTE_FIELDS = ['kind', 'ncf', 'noteDate', 'reason', 'goodsAmount', 'servicesAmount', 'itbis', 'taxes', 'returned', 'purchaseVersion', 'warehouseId', ...CASH_PAYMENT_FIELDS]
const EXPENSE_FIELDS = ['category', 'concept', 'amount', 'itbisRate']

type Stored = {
  id: string
  number: string
  request: CreatePurchaseRequest
  supplierName: string
  /** Name of each purchase line, stored when writing. */
  productNames: (string | null)[]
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

type CompanyStore = { rows: Stored[]; nextNumber: number; idempotency: Map<string, string> }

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
  const supplier = (i: number) => supplierIdOf(companyId, i)
  const line = (product: number, quantity: string, unitCost: string, discountPercent = '0.00', itbisRate = '18.00') =>
    ({ productId: productIdOf(companyId, product), quantity, unitCost, discountPercent, itbisRate })
  const asset = (description: string, quantity: string, unitCost: string) =>
    ({ description, quantity, unitCost, discountPercent: '0.00', itbisRate: '18.00' })
  const base = (i: number, s: number, credit: boolean, status: PurchaseStatus = 'REGISTERED') => {
    const documentDate = new Date(SEED_BASE_TIME + i * 4 * DAY_MS).toISOString().slice(0, 10)
    const due = new Date(SEED_BASE_TIME + (i * 4 + 30) * DAY_MS).toISOString().slice(0, 10)
    return {
      supplierId: supplier(s), documentDate, receiptType: 'CREDITO_FISCAL' as const,
      ncf: `B01${String(10_000_000 + i * 137).slice(0, 8)}`, supplierInvoiceNumber: `FAC-${2400 + i}`,
      paymentCondition: credit ? 'CREDIT' as const : 'CASH' as const, ...(credit ? { dueDate: due } : {}), status,
    }
  }
  return [
    { request: { ...base(0, 0, false), type: 'PURCHASE', receptionStatus: 'COMPLETE', warehouse: 'Almacén principal', lines: [line(3, '10', '250.00')] } },
    { request: { ...base(1, 2, true), type: 'PURCHASE', receptionStatus: 'PENDING', lines: [line(4, '5', '850.00'), line(3, '20', '245.00', '5.00')] } },
    { request: { ...base(2, 1, false), type: 'EXPENSE', receiptType: 'CONSUMO', expense: { category: 'ELECTRICITY', concept: 'Factura de electricidad de noviembre', amount: '8500.00', itbisRate: '18.00' } } },
    { request: { ...base(3, 0, true), type: 'EXPENSE', expense: { category: 'RENT', concept: 'Alquiler del local de diciembre', amount: '35000.00', itbisRate: '0.00' } } },
    { request: { ...base(4, 1, true), type: 'ASSET', assetCategory: 'IT_EQUIPMENT', lines: [asset('Computadora portátil 14"', '2', '32000.00')] }, partial: true },
    { request: { ...base(5, 2, false), type: 'ASSET', assetCategory: 'FURNITURE', lines: [asset('Escritorio ejecutivo', '3', '9500.00'), asset('Silla ergonómica', '3', '6200.00')] } },
    { request: { ...base(6, 1, false), type: 'EXPENSE', expense: { category: 'MAINTENANCE', concept: 'Mantenimiento de aires acondicionados', amount: '4500.00', itbisRate: '18.00' } } },
    { request: { ...base(7, 0, false), type: 'PURCHASE', receptionStatus: 'COMPLETE', lines: [line(3, '5', '250.00', '10.00')] } },
    { request: { ...base(8, 2, true), type: 'EXPENSE', expense: { category: 'TELECOM', concept: 'Plan de internet de la oficina', amount: '3200.00', itbisRate: '18.00' } } },
    { request: { ...base(9, 0, true), type: 'PURCHASE', receptionStatus: 'PENDING', lines: [line(5, '1', '32000.00')] } },
    { request: { ...base(10, 2, false, 'DRAFT'), type: 'PURCHASE', receptionStatus: 'PENDING', lines: [line(4, '2', '850.00')] } },
    { request: { ...base(11, 1, true, 'DRAFT'), type: 'EXPENSE', expense: { category: 'ADVERTISING', concept: 'Publicidad en redes sociales', amount: '6000.00', itbisRate: '18.00' } } },
  ]
}

const numberOf = (n: number) => `CMP-${String(n).padStart(6, '0')}`

function seed(companyId: number): CompanyStore {
  const rows = seedRequests(companyId).map(({ request, partial }, i): Stored => {
    const at = new Date(SEED_BASE_TIME + i * 4 * DAY_MS).toISOString()
    const stored: Stored = {
      id: `00000000-0000-4000-b000-${String(companyId).padStart(4, '0')}${String(i).padStart(8, '0')}`,
      number: numberOf(i + 1), request, ...names(companyId, request), version: 0, createdAt: at, updatedAt: at,
    }
    return partial ? { ...stored, balanceOverride: halfOf(toDetail(companyId, stored).total) } : stored
  })
  return { rows, nextNumber: rows.length + 1, idempotency: new Map() }
}

function companyStore(companyId: number): CompanyStore {
  let current = store.get(companyId)
  if (!current) {
    current = seed(companyId)
    store.set(companyId, current)
  }
  return current
}

/** Empties the memory (between tests). */
export function resetPurchasesMock(): void {
  store.clear()
}

function names(companyId: number, request: CreatePurchaseRequest): Pick<Stored, 'supplierName' | 'productNames'> {
  return {
    supplierName: findMockSupplier(companyId, request.supplierId)?.name ?? UNKNOWN_SUPPLIER,
    productNames: request.type === 'PURCHASE'
      ? request.lines.map((line) => findMockProduct(companyId, line.productId)?.name ?? UNKNOWN_PRODUCT)
      : [],
  }
}

// === Derived responses ===

function toDetail(companyId: number, s: Stored): PurchaseDetail {
  const r = s.request
  const lines: PurchaseLine[] = r.type === 'EXPENSE' ? [] : r.lines.map((input) => ({ ...input, discountPercent: input.discountPercent ?? '0.00' })).map((line, i) => ({
    productId: 'productId' in line ? line.productId : null,
    productName: 'productId' in line ? s.productNames[i] ?? UNKNOWN_PRODUCT : null,
    description: 'description' in line ? line.description : null,
    quantity: line.quantity, unitCost: line.unitCost, discountPercent: line.discountPercent, itbisRate: line.itbisRate,
    ...calculateLine(line),
  }))
  const expenseAmounts = r.type === 'EXPENSE' ? calculateExpense(r.expense) : null
  const taxes = { ...NO_TAXES, ...r.taxes }
  const amounts = withTaxes(expenseAmounts ?? sumAmounts(lines), taxes)
  const net = subtractMoney(amounts.subtotal, amounts.discount)
  const servicesAmount = (r.type === 'PURCHASE' ? undefined : r.servicesAmount) ?? (r.type === 'EXPENSE' ? net : '0.00')
  const registered = r.status === 'REGISTERED'
  const { withholding } = mockWithhold(r.withholding, { taxId: null, ncf: null, date: r.documentDate })
  const balance = !registered ? '0.00' : s.balanceOverride ?? (r.paymentCondition === 'CREDIT' ? amounts.total : '0.00')
  const { credited, debited } = noteTotals(s)
  let paymentStatus: PaymentStatus | null = null
  if (registered) paymentStatus = balance === '0.00' ? 'PAID' : balance === netTotal({ ...amounts, credited, debited }) ? 'PENDING' : 'PARTIAL'
  return {
    id: s.id, companyId, number: s.number, type: r.type, status: r.status, supplierId: r.supplierId, supplierName: s.supplierName,
    documentDate: r.documentDate, supplierInvoiceNumber: r.supplierInvoiceNumber ?? null, receiptType: r.receiptType,
    ncf: r.ncf ?? null, paymentCondition: r.paymentCondition, dueDate: r.dueDate ?? null, notes: r.notes ?? null,
    paymentMethod: r.paymentMethod ?? null, paymentAccount: r.paymentAccount ?? null, paymentReference: r.paymentReference ?? null,
    lines,
    receptionStatus: r.type === 'PURCHASE' ? s.receptionStatus ?? r.receptionStatus : null,
    warehouse: r.type === 'PURCHASE' ? r.warehouse ?? null : null, warehouseId: r.type === 'PURCHASE' ? r.warehouseId ?? null : null,
    assetCategory: r.type === 'ASSET' ? r.assetCategory : null,
    expense: r.type === 'EXPENSE' && expenseAmounts ? { ...r.expense, itbis: expenseAmounts.itbis, total: amounts.total } : null,
    costType: r.costType ?? defaultCostType(r.type, r.type === 'EXPENSE' ? r.expense.category : 'OTHER'),
    goodsAmount: subtractMoney(net, servicesAmount), servicesAmount, taxes,
    ...amounts,
    credited, debited, isrWithheld: withholding.isr?.amount ?? '0.00', itbisWithheld: withholding.itbis?.amount ?? '0.00', balance, paymentStatus, version: s.version,
    createdBy: MOCK_CREATED_BY, createdAt: s.createdAt, updatedAt: s.updatedAt,
  }
}

const notesOf = (s: Stored) => (s.notes ?? []).map((n) => n.note)
function noteTotals(s: Stored) {
  const sum = (kind: SupplierNoteKind) => addMoney(...notesOf(s).filter((n) => n.kind === kind).map((n) => n.total))
  return { credited: sum('CREDIT'), debited: sum('DEBIT') }
}

function toNotes(companyId: number, s: Stored): SupplierNotes {
  const notes = notesOf(s)
  const returnedOf = (id: string) => addQuantities('0', ...notes.flatMap((n) => n.returned).filter((l) => l.productId === id).map((l) => l.quantity))
  const returnable = s.request.type !== 'PURCHASE' ? [] : toReceptions(companyId, s).products
    .map(({ productId, productName, received }) => ({ productId, productName, quantity: subtractQuantities(received, returnedOf(productId)),
      serials: (s.receptions ?? []).flatMap((r) => r.reception.lines).filter((l) => l.productId === productId).flatMap((l) => l.serials)
        .filter((serial) => !notes.some((n) => n.returned.some((l) => l.productId === productId && l.serials.includes(serial)))) }))
    .filter((p) => p.quantity !== '0')
  return { purchaseId: s.id, purchaseVersion: s.version, notes, returnable }
}

const noteTaxes = (body: { taxes?: unknown }): AddedTaxes => ({ ...NO_ADDED_TAXES, ...body.taxes as Partial<AddedTaxes> | undefined })

/** Errors `field: message` of the body of a supplier's note. */
function validateNote(raw: unknown, purchase: PurchaseDetail, data: SupplierNotes, sameSupplier: readonly SupplierNote[]): string[] {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return ['body: Debe ser un objeto JSON']
  const body = raw as Record<string, unknown>
  const errors = Object.keys(body).filter((k) => !NOTE_FIELDS.includes(k)).map((k) => `${k}: ${NOT_ALLOWED}`)
  if (purchase.status === 'DRAFT') errors.push('purchaseId: Un borrador no admite notas')
  else if (purchase.ncf === null) errors.push('purchaseId: La operación no tiene NCF: no hay comprobante que modificar')
  if (typeof body.purchaseVersion !== 'number') errors.push('purchaseVersion: Es obligatorio')
  const returned = (Array.isArray(body.returned) ? body.returned : []) as { productId: string; quantity: string }[]
  returned.forEach((l, i) => {
    if (body.kind !== 'CREDIT') errors.push('returned: Solo una nota de crédito devuelve mercancía')
    else if (!data.returnable.some((r) => r.productId === l.productId)) errors.push(`returned[${i}].productId: El producto no se ha recibido en esta compra`)
  })
  const repeated = sameSupplier.find((n) => n.ncf === body.ncf)
  if (repeated) errors.push(`ncf: Ya está registrado en la nota ${repeated.number}`)
  const text = (key: string, fallback = '') => (typeof body[key] === 'string' ? body[key] : fallback)
  const taxes = noteTaxes(body)
  errors.push(...Object.keys(body.taxes ?? {}).filter((k) => !(k in NO_ADDED_TAXES)).map((k) => `taxes.${k}: ${NOT_ALLOWED}`))
  const values = {
    kind: body.kind as SupplierNoteKind, ncf: text('ncf'), noteDate: text('noteDate'), reason: text('reason'),
    goodsAmount: text('goodsAmount', '0.00'), servicesAmount: text('servicesAmount', '0.00'), itbis: text('itbis', '0.00'),
    taxes: addedTaxesFormValues(taxes),
    returned: Object.fromEntries(returned.map((l) => [l.productId, l.quantity])),
    paymentMethod: text('paymentMethod', 'CASH') as PaymentMethod, paymentAccount: text('paymentAccount'), paymentReference: text('paymentReference'), returnedSerials: {},
  }
  const parsed = supplierNoteSchema({ purchase, data, quantityDecimals: QUANTITY_MAX_DECIMALS, today: todayIso() }).safeParse(values)
  for (const { path, message } of parsed.error?.issues ?? []) {
    errors.push(`${path[0] === 'returned' ? `returned[${returned.findIndex((l) => l.productId === path[1])}].quantity` : path.join('.')}: ${message}`)
  }
  if (parsed.success && toCents(notePreview(purchase, { ...parsed.data, taxes }).settled) === 0n) {
    for (const key of CASH_PAYMENT_FIELDS) if (body[key] !== undefined) errors.push(`${key}: No aplica: la nota solo cambia el saldo pendiente`)
  }
  return errors
}

/** Adds up each product's lines and subtracts what was received, like the backend's `PurchaseReceptions`. */
function toReceptions(companyId: number, s: Stored): PurchaseReceptions {
  const detail = toDetail(companyId, s)
  const receptions = (s.receptions ?? []).map((r) => r.reception)
  const sum = (id: string, lines: readonly { productId: string | null; quantity: string }[]) =>
    addQuantities('0', ...lines.filter((l) => l.productId === id).map((l) => normalizeQuantity(l.quantity) ?? '0'))
  const complete = detail.receptionStatus === 'COMPLETE'
  return {
    purchaseId: s.id, receptionStatus: detail.receptionStatus ?? 'PENDING', purchaseVersion: s.version, receptions,
    products: [...new Set(detail.lines.map((l) => l.productId ?? ''))].map((productId) => {
      const ordered = sum(productId, detail.lines)
      const received = complete ? ordered : sum(productId, receptions.flatMap((r) => r.lines))
      const productName = detail.lines.find((l) => l.productId === productId)?.productName ?? UNKNOWN_PRODUCT
      return { productId, productName, ordered, received, pending: subtractQuantities(ordered, received) }
    }),
  }
}

/** Errors `field: message` of the body of a receipt of goods. */
function validateReception(companyId: number, raw: unknown, current: PurchaseReceptions): string[] {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return ['body: Debe ser un objeto JSON']
  const body = raw as Record<string, unknown>
  const errors = Object.keys(body).filter((k) => !['receptionDate', 'notes', 'lines', 'purchaseVersion', 'warehouseId'].includes(k)).map((k) => `${k}: ${NOT_ALLOWED}`)
  if (typeof body.purchaseVersion !== 'number') errors.push('purchaseVersion: Es obligatorio')
  const lines = (Array.isArray(body.lines) ? body.lines : []) as { productId?: string; quantity?: string; lot?: string; expiresOn?: string; serials?: string[] }[]
  if (lines.length === 0) return [...errors, 'lines: Debe tener entre 1 y 200 líneas']
  const products = lines.map((l) => current.products.find((p) => p.productId === l.productId))
  products.forEach((product, i) => {
    if (!product) errors.push(`lines[${i}].productId: El producto no está en la compra`)
    else if (lines.findIndex((l) => l.productId === lines[i].productId && l.lot === lines[i].lot) !== i) errors.push(`lines[${i}].productId: El producto está repetido`)
    else if (!/[1-9]/.test(lines[i].quantity ?? '')) errors.push(`lines[${i}].quantity: Debe ser mayor que 0`)
  })
  const controlledBy = (tracking: 'LOT' | 'SERIAL') =>
    new Set(products.flatMap((p) => (p && findMockProduct(companyId, p.productId)?.tracking === tracking ? [p.productId] : [])))
  const byLot = controlledBy('LOT')
  const bySerial = controlledBy('SERIAL')
  lines.forEach(({ productId = '', quantity = '', serials }, i) => {
    const problem = serialsError(serials, quantity, bySerial.has(productId), (serial) => (isInStock(companyId, productId, serial) ? alreadyInStock(serial) : null))
    if (problem) errors.push(`lines[${i}].serials: ${problem}`)
  })
  lines.forEach((l, i) => { if (l.lot && !byLot.has(l.productId ?? '')) errors.push(`lines[${i}].lot: Este producto no se controla por lote`) })
  if (errors.length > 0) return errors
  const parsed = receptionSchema(products.flatMap((p) => p ?? []), QUANTITY_MAX_DECIMALS, todayIso(), { byLot, bySerial }).safeParse({
    receptionDate: String(body.receptionDate ?? ''), notes: body.notes ?? '', lines: lines.map((l) => ({ lot: '', expiresOn: '', serials: [], ...l })),
  })
  return (parsed.error?.issues ?? []).map(({ path, message }) =>
    `${toApiPath(path)}: ${message}`)
}

function toSummary(d: PurchaseDetail): PurchaseSummary {
  const first = d.lines[0]
  return {
    id: d.id, number: d.number, supplierId: d.supplierId, supplierName: d.supplierName, documentDate: d.documentDate,
    type: d.type, total: d.total, credited: d.credited, debited: d.debited, balance: d.balance, paymentStatus: d.paymentStatus, status: d.status,
    concept: d.expense?.concept ?? first?.productName ?? first?.description ?? '',
    lineCount: d.lines.length,
  }
}

function totalsOf(rows: readonly PurchaseDetail[]): PurchasesTotals {
  const registered = rows.filter((d) => d.status === 'REGISTERED')
  const sum = (list: readonly PurchaseDetail[], pick: (d: PurchaseDetail) => string) => addMoney(...list.map(pick))
  const ofType = (type: PurchaseDetail['type']) => sum(registered.filter((d) => d.type === type), netTotal)
  const total = sum(registered, netTotal)
  const outstanding = sum(registered, (d) => d.balance)
  return {
    purchases: ofType('PURCHASE'), expenses: ofType('EXPENSE'), assets: ofType('ASSET'),
    outstanding, paid: subtractMoney(total, outstanding), total,
  }
}

function matches(d: PurchaseDetail, search: string): boolean {
  const text = fold(search)
  return [d.number, d.supplierName, d.supplierInvoiceNumber, d.expense?.concept, ...d.lines.flatMap((l) => [l.productName, l.description])]
    .some((v) => v != null && fold(v).includes(text))
}

// === Validation ===

/** Errors `field: message` (one per field, paths like `lines[0].quantity`) or the normalized body. */
export function validatePurchase(companyId: number, raw: unknown): { errors: string[] } | { request: CreatePurchaseRequest } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { errors: ['body: Debe ser un objeto JSON'] }
  const body = raw as Record<string, unknown>
  const errors = new Map<string, string>()
  const add = (field: string, message: string) => { if (!errors.has(field)) errors.set(field, message) }
  const type = typeof body.type === 'string' ? body.type : ''

  const allowed = new Set([...COMMON_FIELDS, 'withholding', 'taxes', ...(FIELDS_BY_TYPE[type] ?? [])])
  for (const key of Object.keys(body)) if (!allowed.has(key)) add(key, NOT_ALLOWED)
  if (type === 'PURCHASE' && body.servicesAmount !== undefined) add('servicesAmount', NOT_ALLOWED)
  const text = (value: unknown) => (typeof value === 'string' ? value : '')
  for (const key of COMMON_FIELDS) {
    if (body[key] !== undefined && typeof body[key] !== 'string') add(key, 'Debe ser texto')
  }
  if (body.status !== 'DRAFT' && body.status !== 'REGISTERED') add('status', 'Valor no permitido. Valores: DRAFT, REGISTERED')
  if (body.paymentCondition === 'CASH' && body.dueDate !== undefined) add('dueDate', 'Solo aplica con pago a crédito')
  if (body.paymentCondition === 'CREDIT') for (const key of CASH_PAYMENT_FIELDS) if (body[key] !== undefined) add(key, ONLY_CASH)
  if (body.withholding !== undefined && (body.paymentCondition !== 'CASH' || body.status !== 'REGISTERED')) {
    add('withholding', 'Solo al registrar un pago de contado')
  }
  if (body.paymentAccount !== undefined && !UUID.test(text(body.paymentAccount))) add('paymentAccount', 'Debe ser un UUID')
  if (body.receiptType === 'OTRO' && body.ncf !== undefined) add('ncf', 'No aplica con este tipo de comprobante')

  const rawLines = Array.isArray(body.lines) ? body.lines : []
  if (body.lines !== undefined && !Array.isArray(body.lines)) add('lines', 'Debe ser una lista')
  rawLines.forEach((line, i) => {
    if (line === null || typeof line !== 'object') return add(`lines[${i}]`, 'Debe ser un objeto')
    for (const key of Object.keys(line)) if (!(LINE_FIELDS[type] ?? []).includes(key)) add(`lines[${i}].${key}`, NOT_ALLOWED)
  })
  const expense = (body.expense && typeof body.expense === 'object' ? body.expense : {}) as Record<string, unknown>
  for (const key of Object.keys(expense)) if (!EXPENSE_FIELDS.includes(key)) add(`expense.${key}`, NOT_ALLOWED)

  const taxes = (body.taxes && typeof body.taxes === 'object' ? body.taxes : {}) as Partial<PurchaseTaxes>
  for (const key of Object.keys(taxes)) if (!(key in NO_TAXES)) add(`taxes.${key}`, NOT_ALLOWED)

  const input = {
    type, supplierId: text(body.supplierId), documentDate: text(body.documentDate),
    supplierInvoiceNumber: text(body.supplierInvoiceNumber), receiptType: text(body.receiptType), ncf: text(body.ncf),
    paymentCondition: text(body.paymentCondition), dueDate: text(body.dueDate), notes: text(body.notes),
    // A draft may not carry the payment method: the form's schema always has one.
    paymentMethod: (body.paymentMethod === undefined ? 'CASH' : text(body.paymentMethod)) as CashPaymentValues['paymentMethod'],
    paymentAccount: text(body.paymentAccount), paymentReference: text(body.paymentReference),
    ...withholdingValuesOf(body.withholding),
    lines: rawLines.map((line) => {
      const l = (line ?? {}) as Record<string, unknown>
      return {
        productId: text(l.productId), description: text(l.description), quantity: text(l.quantity),
        unitCost: text(l.unitCost), discountPercent: l.discountPercent === undefined ? '0' : text(l.discountPercent), itbisRate: text(l.itbisRate),
      }
    }),
    receptionStatus: text(body.receptionStatus), warehouse: text(body.warehouse), warehouseId: text(body.warehouseId), assetCategory: text(body.assetCategory),
    expense: { category: text(expense.category), concept: text(expense.concept), amount: text(expense.amount), itbisRate: text(expense.itbisRate) },
    costType: body.costType === undefined && PURCHASE_TYPES.includes(type as PurchaseType)
      ? defaultCostType(type as PurchaseType, expense.category as ExpenseCategory) : text(body.costType),
    nature: body.servicesAmount === undefined ? defaultNature(type as PurchaseType) : 'BOTH',
    servicesAmount: body.servicesAmount === undefined ? '0.00' : text(body.servicesAmount),
    // The amounts exactly as they arrive: the form is the one that calculates them according to the chosen use.
    taxes: { ...taxesFormValues({ ...NO_TAXES, ...taxes }), added: true, itbisUse: 'SPLIT' },
  } as unknown as PurchaseFormValues
  const parsed = purchaseSchema(QUANTITY_MAX_DECIMALS).safeParse(input)
  for (const issue of parsed.error?.issues ?? []) add(toApiPath(issue.path) || 'body', issue.message)

  if (parsed.success && body.status === 'REGISTERED') {
    if (body.paymentCondition === 'CASH' && body.paymentMethod === undefined) add('paymentMethod', REQUIRED)
    // A services amount of zero is "all goods": only the form asks for it to be greater than 0.
    for (const { path, message } of registrationIssues(parsed.data, todayIso())) if (path !== 'servicesAmount') add(path.replace(/\.(\d+)/g, '[$1]'), message)
  }

  const supplier = findMockSupplier(companyId, input.supplierId)
  for (const error of mockWithhold(body.withholding as CreatePurchaseRequest['withholding'],
    { taxId: supplier?.taxId ?? null, ncf: input.ncf, date: input.documentDate }).errors) add(error.split(': ')[0], error.split(': ').slice(1).join(': '))
  if (supplier && supplier.status !== 'ACTIVE') add('supplierId', 'El proveedor no está activo')
  if (type === 'PURCHASE') {
    input.lines.forEach((line, i) => {
      const product = findMockProduct(companyId, line.productId)
      if (product && (product.type !== 'PRODUCT' || product.status !== 'ACTIVE')) {
        add(`lines[${i}].productId`, 'Debe ser un producto activo del catálogo')
      }
    })
  }
  if (errors.size > 0 || !parsed.success) return { errors: [...errors].map(([field, message]) => `${field}: ${message}`) }
  const request = toPurchaseRequest(parsed.data, body.status as PurchaseStatus)
  if (body.paymentMethod === undefined) delete request.paymentMethod
  return { request }
}

const isReceivable = (s: Stored) => s.request.status === 'REGISTERED' && s.request.type === 'PURCHASE'

const invalid = (errors: readonly string[]) => respond(400, false, 'Error de validación', errors.join('; '))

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
      if (errors.length > 0) return invalid(errors)

      const matching = companyStore(companyId).rows.map((s) => toDetail(companyId, s)).filter((d) =>
        (!type || d.type === type)
        && (!status || (status === 'DRAFT' ? d.status === 'DRAFT' : d.paymentStatus === status))
        && (!from || d.documentDate >= from) && (!to || d.documentDate <= to)
        && (!search || matches(d, search)))
      const direction = sort === '-documentDate' ? -1 : 1
      matching.sort((a, b) => direction * a.documentDate.localeCompare(b.documentDate) || b.number.localeCompare(a.number))
      return respond(200, true, 'Operaciones obtenidas', {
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
      if (!key || !UUID.test(key)) return invalid(['Idempotency-Key: Es obligatorio y debe ser un UUID'])
      const body: unknown = await request.json().catch(() => null)
      // From here on there is no `await`: two requests with the same key cannot interleave.
      const current = companyStore(companyId)
      const repeated = current.idempotency.get(key)
      const previous = repeated && current.rows.find((s) => s.id === repeated)
      // The same key returns what was created the first time, without creating another registered document.
      if (previous) return respond(201, true, 'Operación registrada correctamente', toDetail(companyId, previous))
      const result = validatePurchase(companyId, body)
      if ('errors' in result) return invalid(result.errors)
      const now = new Date().toISOString()
      const created: Stored = {
        id: crypto.randomUUID(), number: numberOf(current.nextNumber), request: result.request,
        ...names(companyId, result.request), version: 0, createdAt: now, updatedAt: now,
      }
      current.nextNumber += 1
      current.rows.push(created)
      current.idempotency.set(key, created.id)
      return respond(201, true, 'Operación registrada correctamente', toDetail(companyId, created))
    }),
    http.get(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = companyStore(companyId).rows.find((s) => s.id === params.id)
      return found ? respond(200, true, 'Operación obtenida', toDetail(companyId, found)) : respond(404, false, NOT_FOUND, null)
    }),
    http.get(`${collection}/:id/receptions`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = companyStore(companyId).rows.find((s) => s.id === params.id && isReceivable(s))
      return found ? respond(200, true, 'Recepciones obtenidas', toReceptions(companyId, found)) : respond(404, false, NOT_FOUND, null)
    }),
    http.post(`${collection}/:id/receptions`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key || !UUID.test(key)) return invalid(['Idempotency-Key: Es obligatorio y debe ser un UUID'])
      const body = await request.json().catch(() => null) as CreateReceptionRequest | null
      const current = companyStore(companyId)
      const registered = (s: Stored, reception: Reception) =>
        respond(201, true, 'Recepción registrada correctamente', { reception, purchase: toReceptions(companyId, s) })
      const all = current.rows.flatMap((s) => (s.receptions ?? []).map((r) => ({ s, ...r })))
      const repeated = all.find((r) => r.key === key)
      if (repeated) return registered(repeated.s, repeated.reception)
      const found = current.rows.find((s) => s.id === params.id && isReceivable(s))
      if (!found) return respond(404, false, NOT_FOUND, null)
      const before = toReceptions(companyId, found)
      if (before.receptionStatus === 'COMPLETE' || (body && typeof body.purchaseVersion === 'number' && body.purchaseVersion !== found.version)) return maskedConflict()
      const errors = validateReception(companyId, body, before)
      if (errors.length > 0 || !body) return invalid(errors)
      const reception: Reception = {
        id: crypto.randomUUID(), number: `RCP-${String(all.length + 1).padStart(6, '0')}`, receptionDate: body.receptionDate,
        notes: body.notes, createdBy: 'Usuario de prueba', createdAt: new Date().toISOString(), warehouseId: body.warehouseId ?? null,
        lines: body.lines.map((l) => ({ ...l, lot: l.lot ?? null, expiresOn: l.expiresOn ?? null, serials: l.serials ?? [], productName: before.products.find((p) => p.productId === l.productId)?.productName ?? UNKNOWN_PRODUCT })),
      }
      const updated: Stored = {
        ...found, receptionStatus: 'PARTIAL', receptions: [...found.receptions ?? [], { key, reception }],
        version: found.version + 1, updatedAt: reception.createdAt,
      }
      if (toReceptions(companyId, updated).products.every((p) => p.pending === '0')) updated.receptionStatus = 'COMPLETE'
      current.rows = current.rows.map((s) => (s === found ? updated : s))
      const arrivedAt = reception.warehouseId ?? toDetail(companyId, found).warehouseId ?? defaultWarehouseOf(companyId)
      reception.lines.forEach((l) => moveMockSerials(companyId, l.productId, l.serials, 1, arrivedAt, {
        status: 'IN_STOCK', warehouseId: arrivedAt, purchaseId: found.id, purchaseNumber: toDetail(companyId, found).number,
      }))
      return registered(updated, reception)
    }),
    http.get(`${collection}/:id/supplier-notes`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = companyStore(companyId).rows.find((s) => s.id === params.id)
      return found ? respond(200, true, 'Notas del proveedor obtenidas', toNotes(companyId, found)) : respond(404, false, NOT_FOUND, null)
    }),
    http.post(`${collection}/:id/supplier-notes`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key || !UUID.test(key)) return invalid(['Idempotency-Key: Es obligatorio y debe ser un UUID'])
      const body = await request.json().catch(() => null) as CreateSupplierNoteRequest | null
      const current = companyStore(companyId)
      const all = current.rows.flatMap((s) => (s.notes ?? []).map((n) => ({ s, ...n })))
      const repeated = all.find((n) => n.key === key)
      if (repeated) return respond(201, true, 'Nota registrada correctamente', repeated.note)
      const found = current.rows.find((s) => s.id === params.id)
      if (!found) return respond(404, false, NOT_FOUND, null)
      if (body && typeof body.purchaseVersion === 'number' && body.purchaseVersion !== found.version) return maskedConflict()
      const purchase = toDetail(companyId, found)
      const data = toNotes(companyId, found)
      const errors = validateNote(body, purchase, data, all.filter((n) => n.s.request.supplierId === purchase.supplierId).map((n) => n.note))
      if (errors.length > 0 || !body) return invalid(errors)
      const returnedFrom = body.warehouseId ?? purchase.warehouseId ?? defaultWarehouseOf(companyId)
      const serialProblems = (body.returned ?? []).flatMap(({ productId, quantity, serials }, i) => {
        const problem = serialsError(serials, quantity, findMockProduct(companyId, productId)?.tracking === 'SERIAL',
          (serial) => (isInStock(companyId, productId, serial, returnedFrom) ? null : notAvailable(serial)))
        return problem ? [`returned[${i}].serials: ${problem}`] : []
      })
      if (serialProblems.length > 0) return invalid(serialProblems)
      const amounts = { kind: body.kind, goodsAmount: body.goodsAmount ?? '0.00', servicesAmount: body.servicesAmount ?? '0.00', itbis: body.itbis ?? '0.00', taxes: noteTaxes(body) }
      const { total, balance, settled } = notePreview(purchase, amounts)
      const note: SupplierNote = {
        id: crypto.randomUUID(), number: `NPR-${String(all.length + 1).padStart(6, '0')}`, ...amounts, ncf: body.ncf, noteDate: body.noteDate,
        reason: body.reason, total, settled, paymentMethod: body.paymentMethod ?? null, paymentAccount: body.paymentAccount ?? null,
        paymentReference: body.paymentReference ?? null, createdBy: 'Usuario de prueba', createdAt: new Date().toISOString(), warehouseId: body.warehouseId ?? null,
        returned: (body.returned ?? []).map((l) => ({ ...l, serials: l.serials ?? [], productName: data.returnable.find((r) => r.productId === l.productId)?.productName ?? UNKNOWN_PRODUCT })),
      }
      const updated: Stored = {
        ...found, notes: [...found.notes ?? [], { key, note }], balanceOverride: balance, version: found.version + 1, updatedAt: note.createdAt,
      }
      current.rows = current.rows.map((s) => (s === found ? updated : s))
      note.returned.forEach((l) => moveMockSerials(companyId, l.productId, l.serials, -1, returnedFrom, { status: 'RETURNED_TO_SUPPLIER' }))
      return respond(201, true, 'Nota registrada correctamente', note)
    }),
    http.put(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { version, rest, errors } = splitVersion(await request.json().catch(() => null))
      const current = companyStore(companyId)
      const found = current.rows.find((s) => s.id === params.id)
      if (!found) return respond(404, false, NOT_FOUND, null)
      const result = validatePurchase(companyId, rest)
      if ('errors' in result) return invalid([...result.errors, ...errors])
      if (errors.length > 0) return invalid(errors)
      // A registered document is immutable; a draft is only edited with its current version.
      if (found.request.status === 'REGISTERED' || version !== found.version) return maskedConflict()
      const updated: Stored = {
        ...found, request: result.request, ...names(companyId, result.request),
        version: found.version + 1, updatedAt: new Date().toISOString(),
      }
      current.rows = current.rows.map((s) => (s === found ? updated : s))
      return respond(200, true, 'Operación actualizada correctamente', toDetail(companyId, updated))
    }),
  ]
}
