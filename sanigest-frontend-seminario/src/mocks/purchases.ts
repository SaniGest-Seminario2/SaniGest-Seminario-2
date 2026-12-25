import { delay, http } from 'msw'
import { toApiPath, toPurchaseRequest } from '@/features/purchases/model/mappers'
import { receptionSchema } from '@/features/purchases/model/receptionSchema'
import { purchaseSchema, registrationIssues, type PurchaseFormValues } from '@/features/purchases/model/schemas'
import {
  addMoney, calculateExpense, calculateLine, halfOf, subtractMoney, sumAmounts,
} from '@/features/purchases/model/totals'
import {
  PURCHASE_TYPES, STATUS_FILTERS, type CreatePurchaseRequest, type PaymentStatus, type PurchaseDetail, type PurchaseLine,
  type PurchaseReceptions, type Reception, type ReceptionStatus,
  type CreateReceptionRequest, type PurchaseStatus, type PurchaseSummary, type PurchasesTotals,
} from '@/features/purchases/model/types'
import {
  CASH_PAYMENT_FIELDS, ONLY_CASH, type CashPaymentValues,
} from '@/features/shared-ledger/model/cashPayment'
import { apiBaseUrl } from '@/shared/config/env'
import { REQUIRED } from '@/shared/forms/fieldSchemas'
import { isIsoDate } from '@/shared/hooks/useListQueryParams'
import { todayIso } from '@/shared/lib/businessDate'
import { addQuantities, normalizeQuantity, QUANTITY_MAX_DECIMALS, subtractQuantities } from '@/shared/lib/quantity'
import { findMockProduct } from './products'
import { findMockSupplier } from './suppliers'
import {
  companyOf, dateParam, enumParam, fold, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respond, splitVersion,
} from './support'

/**
 * Backend simulado de compras y gastos, fiel al contrato propuesto (src/features/purchases/api/contract.md): para los
 * tests (MSW en Node) y, con VITE_MOCK_PURCHASES, en el navegador. Guarda el cuerpo de escritura de cada registro y
 * deriva de ahí los importes (con la misma regla que la vista previa), el listado y los indicadores.
 *
 * Los nombres de proveedores y productos salen de los mocks de proveedores y productos (sus datos de ejemplo son los
 * mismos en cada empresa). Un id que esos mocks no conocen (p. ej. de la API real) se acepta con un nombre genérico.
 * Cada empresa arranca con {@link PURCHASES_SEED} registros, siempre los mismos.
 */

const UNKNOWN_SUPPLIER = 'Proveedor (nombre no disponible)'
const UNKNOWN_PRODUCT = 'Producto (nombre no disponible)'
const NOT_ALLOWED = 'campo no permitido'
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

const COMMON_FIELDS = ['type', 'supplierId', 'documentDate', 'supplierInvoiceNumber', 'receiptType', 'ncf', 'paymentCondition',
  'dueDate', ...CASH_PAYMENT_FIELDS, 'notes', 'status']
const FIELDS_BY_TYPE: Readonly<Record<string, readonly string[]>> = {
  PURCHASE: ['lines', 'receptionStatus', 'warehouse'],
  ASSET: ['lines', 'assetCategory'],
  EXPENSE: ['expense'],
}
const LINE_FIELDS: Readonly<Record<string, readonly string[]>> = {
  PURCHASE: ['productId', 'quantity', 'unitCost', 'discountPercent', 'itbisRate'],
  ASSET: ['description', 'quantity', 'unitCost', 'discountPercent', 'itbisRate'],
}
const EXPENSE_FIELDS = ['category', 'concept', 'amount', 'itbisRate']

type Stored = {
  id: string
  number: string
  request: CreatePurchaseRequest
  supplierName: string
  /** Nombre de cada línea de compra, guardado al escribir. */
  productNames: (string | null)[]
  /** Solo en los datos de ejemplo con pago parcial. */
  balanceOverride?: string
  /** Lo que dejaron las recepciones; sin ellas, la elegida al registrar. */
  receptionStatus?: ReceptionStatus
  receptions?: { key: string; reception: Reception }[]
  version: number
  createdAt: string
  updatedAt: string
}

type CompanyStore = { rows: Stored[]; nextNumber: number; idempotency: Map<string, string> }

const store = new Map<number, CompanyStore>()

// === Datos de ejemplo ===

export const PURCHASES_SEED = 12
const SEED_BASE_TIME = Date.UTC(2026, 10, 3, 14)
const DAY_MS = 86_400_000

const supplierIdOf = (companyId: number, index: number) =>
  `00000000-0000-4000-8000-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`
const productIdOf = (companyId: number, index: number) =>
  `00000000-0000-4000-a000-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`

/** Proveedores 0–2 (los de la maqueta) y productos 3–5 (Papel bond A4, Cartucho de tinta, Computadora portátil). */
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
    { request: { ...base(8, 2, true), type: 'EXPENSE', expense: { category: 'TELECOM', concept: 'Internet y telefonía', amount: '3200.00', itbisRate: '18.00' } } },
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

/** Vacía la memoria (entre tests). */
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

// === Respuestas derivadas ===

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
  const amounts = expenseAmounts ?? sumAmounts(lines)
  const registered = r.status === 'REGISTERED'
  const balance = !registered ? '0.00' : s.balanceOverride ?? (r.paymentCondition === 'CREDIT' ? amounts.total : '0.00')
  let paymentStatus: PaymentStatus | null = null
  if (registered) paymentStatus = balance === '0.00' ? 'PAID' : balance === amounts.total ? 'PENDING' : 'PARTIAL'
  return {
    id: s.id, companyId, number: s.number, type: r.type, status: r.status, supplierId: r.supplierId, supplierName: s.supplierName,
    documentDate: r.documentDate, supplierInvoiceNumber: r.supplierInvoiceNumber ?? null, receiptType: r.receiptType,
    ncf: r.ncf ?? null, paymentCondition: r.paymentCondition, dueDate: r.dueDate ?? null, notes: r.notes ?? null,
    paymentMethod: r.paymentMethod ?? null, paymentAccount: r.paymentAccount ?? null, paymentReference: r.paymentReference ?? null,
    lines,
    receptionStatus: r.type === 'PURCHASE' ? s.receptionStatus ?? r.receptionStatus : null,
    warehouse: r.type === 'PURCHASE' ? r.warehouse ?? null : null,
    assetCategory: r.type === 'ASSET' ? r.assetCategory : null,
    expense: r.type === 'EXPENSE' && expenseAmounts ? { ...r.expense, itbis: expenseAmounts.itbis, total: expenseAmounts.total } : null,
    ...amounts,
    balance, paymentStatus, version: s.version, createdAt: s.createdAt, updatedAt: s.updatedAt,
  }
}

/** Suma las líneas de cada producto y le resta lo recibido, como `PurchaseReceptions` del backend. */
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

/** Errores `campo: mensaje` del cuerpo de una recepción. */
function validateReception(raw: unknown, current: PurchaseReceptions): string[] {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return ['body: Debe ser un objeto JSON']
  const body = raw as Record<string, unknown>
  const errors = Object.keys(body).filter((k) => !['receptionDate', 'notes', 'lines', 'purchaseVersion'].includes(k)).map((k) => `${k}: ${NOT_ALLOWED}`)
  if (typeof body.purchaseVersion !== 'number') errors.push('purchaseVersion: Es obligatorio')
  const lines = (Array.isArray(body.lines) ? body.lines : []) as { productId?: string; quantity?: string }[]
  if (lines.length === 0) return [...errors, 'lines: Debe tener entre 1 y 200 líneas']
  const products = lines.map((l) => current.products.find((p) => p.productId === l.productId))
  products.forEach((product, i) => {
    if (!product) errors.push(`lines[${i}].productId: El producto no está en la compra`)
    else if (products.indexOf(product) !== i) errors.push(`lines[${i}].productId: El producto está repetido`)
    else if (!/[1-9]/.test(lines[i].quantity ?? '')) errors.push(`lines[${i}].quantity: Debe ser mayor que 0`)
  })
  if (errors.length > 0) return errors
  const parsed = receptionSchema(products.flatMap((p) => p ?? []), QUANTITY_MAX_DECIMALS, todayIso()).safeParse({
    receptionDate: String(body.receptionDate ?? ''), notes: body.notes ?? '', quantities: lines.map((l) => ({ value: l.quantity })),
  })
  return (parsed.error?.issues ?? []).map(({ path, message }) =>
    `${path[0] === 'quantities' ? `lines[${String(path[1])}].quantity` : String(path[0])}: ${message}`)
}

function toSummary(d: PurchaseDetail): PurchaseSummary {
  const first = d.lines[0]
  return {
    id: d.id, number: d.number, supplierId: d.supplierId, supplierName: d.supplierName, documentDate: d.documentDate,
    type: d.type, total: d.total, balance: d.balance, paymentStatus: d.paymentStatus, status: d.status,
    concept: d.expense?.concept ?? first?.productName ?? first?.description ?? '',
    lineCount: d.lines.length,
  }
}

function totalsOf(rows: readonly PurchaseDetail[]): PurchasesTotals {
  const registered = rows.filter((d) => d.status === 'REGISTERED')
  const sum = (list: readonly PurchaseDetail[], pick: (d: PurchaseDetail) => string) => addMoney(...list.map(pick))
  const ofType = (type: PurchaseDetail['type']) => sum(registered.filter((d) => d.type === type), (d) => d.total)
  const total = sum(registered, (d) => d.total)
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

// === Validación ===

/** Errores `campo: mensaje` (uno por campo, rutas como `lines[0].quantity`) o el cuerpo normalizado. */
export function validatePurchase(companyId: number, raw: unknown): { errors: string[] } | { request: CreatePurchaseRequest } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { errors: ['body: Debe ser un objeto JSON'] }
  const body = raw as Record<string, unknown>
  const errors = new Map<string, string>()
  const add = (field: string, message: string) => { if (!errors.has(field)) errors.set(field, message) }
  const type = typeof body.type === 'string' ? body.type : ''

  const allowed = new Set([...COMMON_FIELDS, ...(FIELDS_BY_TYPE[type] ?? [])])
  for (const key of Object.keys(body)) if (!allowed.has(key)) add(key, NOT_ALLOWED)
  const text = (value: unknown) => (typeof value === 'string' ? value : '')
  for (const key of COMMON_FIELDS) {
    if (body[key] !== undefined && typeof body[key] !== 'string') add(key, 'Debe ser texto')
  }
  if (body.status !== 'DRAFT' && body.status !== 'REGISTERED') add('status', 'Valor no permitido. Valores: DRAFT, REGISTERED')
  if (body.paymentCondition === 'CASH' && body.dueDate !== undefined) add('dueDate', 'Solo aplica con pago a crédito')
  if (body.paymentCondition === 'CREDIT') for (const key of CASH_PAYMENT_FIELDS) if (body[key] !== undefined) add(key, ONLY_CASH)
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

  const input = {
    type, supplierId: text(body.supplierId), documentDate: text(body.documentDate),
    supplierInvoiceNumber: text(body.supplierInvoiceNumber), receiptType: text(body.receiptType), ncf: text(body.ncf),
    paymentCondition: text(body.paymentCondition), dueDate: text(body.dueDate), notes: text(body.notes),
    // Un borrador puede no traer el medio: el esquema del formulario siempre tiene uno.
    paymentMethod: (body.paymentMethod === undefined ? 'CASH' : text(body.paymentMethod)) as CashPaymentValues['paymentMethod'],
    paymentAccount: text(body.paymentAccount), paymentReference: text(body.paymentReference),
    lines: rawLines.map((line) => {
      const l = (line ?? {}) as Record<string, unknown>
      return {
        productId: text(l.productId), description: text(l.description), quantity: text(l.quantity),
        unitCost: text(l.unitCost), discountPercent: l.discountPercent === undefined ? '0' : text(l.discountPercent), itbisRate: text(l.itbisRate),
      }
    }),
    receptionStatus: text(body.receptionStatus), warehouse: text(body.warehouse), assetCategory: text(body.assetCategory),
    expense: { category: text(expense.category), concept: text(expense.concept), amount: text(expense.amount), itbisRate: text(expense.itbisRate) },
  } as unknown as PurchaseFormValues
  const parsed = purchaseSchema(QUANTITY_MAX_DECIMALS).safeParse(input)
  for (const issue of parsed.error?.issues ?? []) add(toApiPath(issue.path) || 'body', issue.message)

  if (parsed.success && body.status === 'REGISTERED') {
    if (body.paymentCondition === 'CASH' && body.paymentMethod === undefined) add('paymentMethod', REQUIRED)
    for (const { path, message } of registrationIssues(parsed.data, todayIso())) add(path.replace(/\.(\d+)/g, '[$1]'), message)
  }

  const supplier = findMockSupplier(companyId, input.supplierId)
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
      // Desde aquí no hay `await`: dos peticiones con la misma clave no pueden cruzarse.
      const current = companyStore(companyId)
      const repeated = current.idempotency.get(key)
      const previous = repeated && current.rows.find((s) => s.id === repeated)
      // La misma clave devuelve lo que se creó la primera vez, sin crear otro registro.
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
      const errors = validateReception(body, before)
      if (errors.length > 0 || !body) return invalid(errors)
      const reception: Reception = {
        id: crypto.randomUUID(), number: `RCP-${String(all.length + 1).padStart(6, '0')}`, receptionDate: body.receptionDate,
        notes: body.notes, createdBy: 'Usuario de prueba', createdAt: new Date().toISOString(),
        lines: body.lines.map((l) => ({ ...l, productName: before.products.find((p) => p.productId === l.productId)?.productName ?? UNKNOWN_PRODUCT })),
      }
      const updated: Stored = {
        ...found, receptionStatus: 'PARTIAL', receptions: [...found.receptions ?? [], { key, reception }],
        version: found.version + 1, updatedAt: reception.createdAt,
      }
      if (toReceptions(companyId, updated).products.every((p) => p.pending === '0')) updated.receptionStatus = 'COMPLETE'
      current.rows = current.rows.map((s) => (s === found ? updated : s))
      return registered(updated, reception)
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
      // Un registro es inmutable; un borrador solo se edita con su versión actual.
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
