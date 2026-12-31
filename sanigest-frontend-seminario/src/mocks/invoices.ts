import { delay, http } from 'msw'
import {
  creditPreview, excludesItbis, quantitiesLeft, onlyLeft, serialsLeft, type CreateCreditNoteRequest, type CreditNote,
} from '@/features/invoices/model/creditNotes'
import { toInvoiceRequest } from '@/features/invoices/model/mappers'
import { EXEMPT, invoiceSchema, type InvoiceFormValues } from '@/features/invoices/model/schemas'
import { NCF_SERIES, PAYMENT_CONDITIONS, type PaymentStatus, type ReceiptType } from '@/shared/types/documents'
import {
  STATUS_FILTERS, type CreateInvoiceRequest, type InvoiceDetail, type InvoiceLine, type InvoiceStatus, type InvoiceSummary,
  type InvoicesTotals, type IssuerDetails,
} from '@/features/invoices/model/types'
import {
  CASH_PAYMENT_FIELDS, cashPaymentIssues, ONLY_CASH, type CashPaymentValues,
} from '@/features/shared-ledger/model/cashPayment'
import { addedTaxesFormValues, NO_ADDED_TAXES, withTaxes, type AddedTaxes } from '@/features/shared-ledger/model/addedTaxes'
import type { QuoteDetail } from '@/features/quotes/model/types'
import type { RecurringDetail } from '@/features/recurring-invoices/model/types'
import type { ProductType, ProductUnit } from '@/features/products/model/types'
import { apiBaseUrl } from '@/shared/config/env'
import { DATE_IN_FUTURE } from '@/shared/forms/decimalFields'
import { REQUIRED } from '@/shared/forms/fieldSchemas'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { toApiPath } from '@/shared/forms/fieldPaths'
import { isIsoDate } from '@/shared/hooks/useListQueryParams'
import { addMoney, calculateLineAmounts, halfOf, subtractMoney, sumAmounts } from '@/shared/lib/decimal'
import { QUANTITY_MAX_DECIMALS } from '@/shared/lib/quantity'
import { findMockCustomer } from './customers'
import { insufficientStock, linesOverStock } from '@/features/invoices/model/stock'
import { defaultWarehouseOf, findMockProduct, moveMockSerials } from './products'
import { isInStock, notAvailable, notInDocument, serialsError } from './serials'
import {
  companyOf, dateParam, enumParam, fold, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respond, splitVersion,
} from './support'

/**
 * Simulated invoicing backend, faithful to the official contract (the backend's docs/invoice-api.md): for the tests
 * (MSW in Node) and, with VITE_MOCK_INVOICES, in the browser. It stores the write body of each invoice and derives
 * from it the amounts (with the same rule as `InvoiceCalculator`), the list and the indicators. It simulates: 400 for
 * `ncf`, for exempt with a rate other than 0, for tax credit without a document and for an exhausted sequence
 * (`exhaustNcfSequence`); masked 409 for the version or for an already issued invoice; and idempotency of the
 * creation by `Idempotency-Key`.
 *
 * The customers come from the customer mock (with VITE_MOCK_INVOICES it is registered too): a customer that mock does
 * not know is rejected. The products may come from the real catalog, which the mock does not see: that is why the
 * sample invoices store their names, and a line with an unknown id is accepted with a generic name.
 */

const UNKNOWN_PRODUCT = 'Producto (nombre no disponible)'
/** billing-service's messages (`InvoicePolicy`, `NcfSequence`). */
export const EXEMPT_RATE = 'Una línea exenta debe tener tasa 0'
export const NCF_EXHAUSTED = 'La secuencia de NCF autorizada para este comprobante está agotada'
const NOT_ALLOWED = 'campo no permitido'
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const FIELDS = ['customerId', 'receiptType', 'paymentCondition', 'issueDate', 'dueDate', ...CASH_PAYMENT_FIELDS, 'notes', 'status', 'lines', 'incomeType', 'taxes', 'warehouseId']
const TEXT_FIELDS = FIELDS.filter((f) => f !== 'lines' && f !== 'taxes')
const LINE_FIELDS = ['productId', 'quantity', 'unitPrice', 'discountPercent', 'itbisRate', 'itbisExempt', 'lot', 'serials']

type Stored = {
  id: string
  number: string
  request: CreateInvoiceRequest
  customerName: string
  customerTaxId: string | null
  /** Name and type of each line, stored when writing. */
  products: { name: string; type: ProductType; unit?: ProductUnit }[]
  ncf: string | null
  creditNotes?: CreditNote[]
  /** Quote it came from, with its prices per product. */
  quote?: { id: string; number: string; prices: Record<string, string> }
  /** Recurring invoice that created it. */
  recurring?: { id: string; prices: Record<string, string> }
  /** Only in the sample invoice with a partial collection. */
  balanceOverride?: string
  version: number
  createdAt: string
  updatedAt: string
}

type CompanyStore = {
  rows: Stored[]
  nextNumber: number
  /** Last sequence number of each NCF series. */
  ncf: Record<ReceiptType, number>
  /** Last authorized sequence number (`ncf_sequences.range_end`); without a value, only the 8 digit limit. */
  ncfRangeEnd: Partial<Record<ReceiptType, number>>
  idempotency: Map<string, string>
  creditNotes: number
}

const store = new Map<number, CompanyStore>()

// === Sample data ===

export const INVOICES_SEED = 12
const SEED_BASE_TIME = Date.UTC(2026, 10, 2, 14)
const DAY_MS = 86_400_000

const customerIdOf = (companyId: number, index: number) =>
  `00000000-0000-4000-9000-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`
const productIdOf = (companyId: number, index: number) =>
  `00000000-0000-4000-a000-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`

/** Items 0–5 of the product mock (the mockup's), with their name stored in case the catalog is the real one. */
const SEED_PRODUCTS: readonly { name: string; type: ProductType; price: string }[] = [
  { name: 'Consultoría administrativa', type: 'SERVICE', price: '18500.00' },
  { name: 'Implementación de procesos', type: 'SERVICE', price: '32000.00' },
  { name: 'Licencia SaniGest mensual', type: 'SERVICE', price: '3250.00' },
  { name: 'Papel bond A4', type: 'PRODUCT', price: '350.00' },
  { name: 'Cartucho de tinta', type: 'PRODUCT', price: '1250.00' },
  { name: 'Computadora portátil', type: 'PRODUCT', price: '42000.00' },
]

type SeedRow = { request: CreateInvoiceRequest; partial?: boolean }

/**
 * Customers of the customer mock: 0 Sarai Rodríguez and 1 Joan Manuel Vásquez (with an RNC, on credit), 2 Ángel Manuel
 * Francis Santana (without a document), 3 Ana Pérez 1, 4 Farmacia 2 and 5 Carmen Báez 3.
 */
function seedRows(companyId: number): SeedRow[] {
  const line = (product: number, quantity: string, discountPercent = '0.00', itbisRate = '18.00', exempt = false) => ({
    productId: productIdOf(companyId, product), quantity, unitPrice: SEED_PRODUCTS[product].price, discountPercent, itbisRate,
    ...(exempt ? { itbisExempt: true as const } : {}),
  })
  const base = (i: number, customer: number, receiptType: ReceiptType, credit: boolean, status: InvoiceStatus = 'ISSUED') => {
    const issueDate = new Date(SEED_BASE_TIME + i * 3 * DAY_MS).toISOString().slice(0, 10)
    const dueDate = new Date(SEED_BASE_TIME + (i * 3 + 30) * DAY_MS).toISOString().slice(0, 10)
    return {
      customerId: customerIdOf(companyId, customer), receiptType, issueDate, status,
      paymentCondition: credit ? 'CREDIT' as const : 'CASH' as const, ...(credit ? { dueDate } : {}),
    }
  }
  return [
    { request: { ...base(0, 0, 'CREDITO_FISCAL', false), lines: [line(0, '1')] } },
    { request: { ...base(1, 1, 'CREDITO_FISCAL', true), lines: [line(3, '10'), line(4, '2', '5.00')], notes: 'Entrega en la oficina principal.' } },
    { request: { ...base(2, 2, 'CONSUMIDOR_FINAL', false), lines: [line(3, '2')] } },
    { request: { ...base(3, 3, 'CONSUMIDOR_FINAL', true), lines: [line(2, '3')] }, partial: true },
    { request: { ...base(4, 4, 'CREDITO_FISCAL', false), lines: [line(5, '1', '10.00')] } },
    { request: { ...base(5, 0, 'CREDITO_FISCAL', true), lines: [line(1, '1')] } },
    { request: { ...base(6, 2, 'CONSUMIDOR_FINAL', false), lines: [line(3, '5'), line(2, '1', '0.00', '0.00', true)] } },
    { request: { ...base(7, 1, 'CREDITO_FISCAL', false), lines: [line(2, '12', '15.00')] } },
    { request: { ...base(8, 5, 'CONSUMIDOR_FINAL', true), lines: [line(4, '4')] } },
    { request: { ...base(9, 4, 'CREDITO_FISCAL', true), lines: [line(3, '50', '0.00', '16.00')] } },
    { request: { ...base(10, 0, 'CREDITO_FISCAL', true, 'DRAFT'), lines: [line(0, '2')] } },
    { request: { ...base(11, 2, 'CONSUMIDOR_FINAL', false, 'DRAFT'), lines: [line(3, '3')] } },
  ]
}

const numberOf = (n: number) => `FAC-${String(n).padStart(6, '0')}`

/** Assigns the next NCF of the receipt's series: `B01`, `B02`, `B14` or `B15` plus 8 digits. */
function nextNcf(current: CompanyStore, receiptType: ReceiptType): string {
  current.ncf[receiptType] += 1
  return `${NCF_SERIES[receiptType]}${String(current.ncf[receiptType]).padStart(8, '0')}`
}

function seed(companyId: number): CompanyStore {
  const current: CompanyStore = {
    rows: [], nextNumber: 1, ncf: { CREDITO_FISCAL: 0, CONSUMIDOR_FINAL: 0, REGIMEN_ESPECIAL: 0, GUBERNAMENTAL: 0 }, ncfRangeEnd: {}, idempotency: new Map(), creditNotes: 0,
  }
  seedRows(companyId).forEach(({ request, partial }, i) => {
    const at = new Date(SEED_BASE_TIME + i * 3 * DAY_MS).toISOString()
    const customer = findMockCustomer(companyId, request.customerId)
    const stored: Stored = {
      id: `00000000-0000-4000-c000-${String(companyId).padStart(4, '0')}${String(i).padStart(8, '0')}`,
      number: numberOf(current.nextNumber), request,
      customerName: customer?.fullName ?? 'Cliente', customerTaxId: customer?.taxId ?? null,
      products: request.lines.map((l) => SEED_PRODUCTS[Number(l.productId.slice(-8))]),
      ncf: request.status === 'ISSUED' ? nextNcf(current, request.receiptType) : null,
      version: 0, createdAt: at, updatedAt: at,
    }
    current.nextNumber += 1
    current.rows.push(partial ? { ...stored, balanceOverride: halfOf(toDetail(companyId, stored).totals.total) } : stored)
  })
  return current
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
export function resetInvoicesMock(): void {
  store.clear()
}

/** Exhausts the receipt's series: the next issue with that type answers 400 in `receiptType` (tests). */
export function exhaustNcfSequence(companyId: number, receiptType: ReceiptType): void {
  const current = companyStore(companyId)
  current.ncfRangeEnd[receiptType] = current.ncf[receiptType]
}

/** Outside the authorized range nothing is issued or consumed. */
const isExhausted = (current: CompanyStore, receiptType: ReceiptType) =>
  current.ncf[receiptType] >= (current.ncfRangeEnd[receiptType] ?? 99_999_999)

const exhausted = () => invalid([`receiptType: ${NCF_EXHAUSTED}`])

// === Derived responses ===

/** Who issues the sample invoices. */
export const MOCK_ISSUER = { name: 'Ferretería Central', taxId: '131000009' }
export const MOCK_ISSUER_DETAILS: IssuerDetails = {
  legalName: 'Ferretería Central SRL', address: 'Av. Duarte 10', municipality: 'Santiago de los Caballeros', province: 'Santiago', email: 'ventas@central.example',
}

function toDetail(companyId: number, s: Stored): InvoiceDetail {
  const r = s.request
  const lines: InvoiceLine[] = r.lines.map((input, i) => {
    const line = { ...input, discountPercent: input.discountPercent ?? '0.00' }
    return {
      serials: line.serials ?? [], productId: line.productId, productName: s.products[i]?.name ?? UNKNOWN_PRODUCT, productType: s.products[i]?.type ?? 'PRODUCT',
      unit: s.products[i]?.unit ?? null,
      quantity: line.quantity, unitPrice: line.unitPrice, discountPercent: line.discountPercent, itbisRate: line.itbisRate,
      itbisExempt: line.itbisExempt === true, lot: line.lot ?? null,
      ...calculateLineAmounts(line),
    }
  })
  const taxes = { ...NO_ADDED_TAXES, ...r.taxes }
  const totals = withTaxes(sumAmounts(lines), taxes)
  const issued = r.status === 'ISSUED'
  // When issuing: cash ends up collected (balance 0) and credit, outstanding for the total.
  const notes = s.creditNotes ?? []
  const credited = addMoney(...notes.map((n) => n.totals.total))
  const initial = !issued ? '0.00' : s.balanceOverride ?? (r.paymentCondition === 'CREDIT' ? totals.total : '0.00')
  // A note lowers the balance first; the rest was returned.
  const balance = subtractMoney(initial, subtractMoney(credited, addMoney(...notes.map((n) => n.refunded))))
  let paymentStatus: PaymentStatus | null = null
  if (issued) paymentStatus = balance === '0.00' ? 'PAID' : balance === subtractMoney(totals.total, credited) ? 'PENDING' : 'PARTIAL'
  return {
    id: s.id, companyId, number: s.number, status: r.status, receiptType: r.receiptType, ncf: s.ncf,
    customerId: r.customerId, customerName: s.customerName, customerTaxId: s.customerTaxId,
    issuerName: issued ? MOCK_ISSUER.name : null, issuerTaxId: issued ? MOCK_ISSUER.taxId : null,
    issuer: issued ? MOCK_ISSUER_DETAILS : null, ncfExpiresOn: issued && r.receiptType !== 'CONSUMIDOR_FINAL' ? '2027-12-31' : null,
    paymentCondition: r.paymentCondition, issueDate: r.issueDate, dueDate: r.dueDate ?? null, notes: r.notes ?? null,
    paymentMethod: r.paymentMethod ?? null, paymentAccount: r.paymentAccount ?? null, paymentReference: r.paymentReference ?? null,
    lines, incomeType: r.incomeType ?? 'OPERATIONS', taxes, totals, balance, paymentStatus, version: s.version, createdAt: s.createdAt, updatedAt: s.updatedAt,
    credited, isrWithheld: '0.00', itbisWithheld: '0.00', electronic: null,
    quote: s.quote ? { id: s.quote.id, number: s.quote.number } : null, recurringInvoiceId: s.recurring?.id ?? null, warehouseId: r.warehouseId ?? null,
  }
}

const toSummary = (d: InvoiceDetail): InvoiceSummary => ({
  id: d.id, number: d.number, customerId: d.customerId, customerName: d.customerName, issueDate: d.issueDate, dueDate: d.dueDate,
  paymentCondition: d.paymentCondition, total: d.totals.total, balance: d.balance, paymentStatus: d.paymentStatus, status: d.status,
  credited: d.credited, electronicStatus: d.electronic?.status ?? null,
})

/** Without drafts and net of credit notes. */
function totalsOf(rows: readonly InvoiceDetail[]): InvoicesTotals {
  const issued = rows.filter((d) => d.status === 'ISSUED')
  const invoiced = addMoney(...issued.map((d) => subtractMoney(d.totals.total, d.credited)))
  const outstanding = addMoney(...issued.map((d) => d.balance))
  return { invoiced, collected: subtractMoney(invoiced, outstanding), outstanding, count: issued.length }
}

const matches = (d: InvoiceDetail, search: string) =>
  [d.number, d.ncf, d.customerName].some((v) => v != null && fold(v).includes(fold(search)))

// === Validation ===

/** Errors `field: message` (one per field, paths like `lines[0].quantity`) or the normalized body and the customer. */
export function validateInvoice(companyId: number, raw: unknown):
  { errors: string[] } | { request: CreateInvoiceRequest; customer: { fullName: string; taxId: string | null } } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { errors: ['body: Debe ser un objeto JSON'] }
  const body = raw as Record<string, unknown>
  const errors = new Map<string, string>()
  const add = (field: string, message: string) => { if (!errors.has(field)) errors.set(field, message) }
  const text = (value: unknown) => (typeof value === 'string' ? value : '')

  // Includes `ncf`: the server assigns the tax number, the client never sends it.
  for (const key of Object.keys(body)) if (!FIELDS.includes(key)) add(key, NOT_ALLOWED)
  for (const key of TEXT_FIELDS) if (body[key] !== undefined && typeof body[key] !== 'string') add(key, 'Debe ser texto')
  if (body.status !== 'DRAFT' && body.status !== 'ISSUED') add('status', 'Valor no permitido. Valores: DRAFT, ISSUED')
  if (body.paymentCondition === 'CASH' && body.dueDate !== undefined) add('dueDate', 'Solo aplica con pago a crédito')
  if (body.paymentCondition === 'CREDIT') for (const key of CASH_PAYMENT_FIELDS) if (body[key] !== undefined) add(key, ONLY_CASH)
  if (body.paymentAccount !== undefined && !UUID.test(text(body.paymentAccount))) add('paymentAccount', 'Debe ser un UUID')

  if (body.lines !== undefined && !Array.isArray(body.lines)) add('lines', 'Debe ser una lista')
  const rawLines = (Array.isArray(body.lines) ? body.lines : []).map((line, i) => {
    if (line === null || typeof line !== 'object' || Array.isArray(line)) {
      add(`lines[${i}]`, 'Debe ser un objeto')
      return {} as Record<string, unknown>
    }
    const l = line as Record<string, unknown>
    for (const key of Object.keys(l)) if (!LINE_FIELDS.includes(key)) add(`lines[${i}].${key}`, NOT_ALLOWED)
    if (l.itbisExempt !== undefined && typeof l.itbisExempt !== 'boolean') add(`lines[${i}].itbisExempt`, 'Debe ser booleano')
    if (l.itbisExempt === true && l.itbisRate !== '0.00') add(`lines[${i}].itbisRate`, EXEMPT_RATE)
    return l
  })

  const taxes = (body.taxes && typeof body.taxes === 'object' ? body.taxes : {}) as Partial<AddedTaxes>
  for (const key of Object.keys(taxes)) if (!(key in NO_ADDED_TAXES)) add(`taxes.${key}`, NOT_ALLOWED)

  const customerId = text(body.customerId)
  const customer = customerId ? findMockCustomer(companyId, customerId) : null
  if (customerId && !customer) add('customerId', 'Debe ser un cliente de la empresa')
  else if (customer && customer.status !== 'ACTIVE') add('customerId', 'El cliente no está activo')

  const input: InvoiceFormValues = {
    customerId,
    // An unknown customer already has its error: the tax credit one is not added.
    customerTaxId: customer ? customer.taxId ?? '' : '-',
    receiptType: text(body.receiptType) as InvoiceFormValues['receiptType'],
    paymentCondition: text(body.paymentCondition) as InvoiceFormValues['paymentCondition'],
    issueDate: text(body.issueDate), dueDate: text(body.dueDate), notes: text(body.notes),
    // A draft may not carry the payment method: the form's schema always has one.
    paymentMethod: (body.paymentMethod === undefined ? 'CASH' : text(body.paymentMethod)) as CashPaymentValues['paymentMethod'],
    paymentAccount: text(body.paymentAccount), paymentReference: text(body.paymentReference),
    incomeType: (body.incomeType ?? 'OPERATIONS') as InvoiceFormValues['incomeType'],
    taxes: { ...addedTaxesFormValues({ ...NO_ADDED_TAXES, ...taxes }), added: true },
    warehouseId: text(body.warehouseId),
    lines: rawLines.map((l) => ({
      productId: text(l.productId), quantity: text(l.quantity), unitPrice: text(l.unitPrice),
      discountPercent: l.discountPercent === undefined ? '0' : text(l.discountPercent),
      itbis: l.itbisExempt === true ? EXEMPT : text(l.itbisRate), lot: text(l.lot),
      serials: Array.isArray(l.serials) ? l.serials.map(String) : [],
    })),
  }
  const parsed = invoiceSchema(QUANTITY_MAX_DECIMALS).safeParse(input)
  // The form's `itbis` field is `itbisRate` in the contract.
  for (const issue of parsed.error?.issues ?? []) add(toApiPath(issue.path).replace(/\.itbis$/, '.itbisRate').replace('taxes.added', 'taxes') || 'body', issue.message)

  input.lines.forEach((line, i) => {
    const product = findMockProduct(companyId, line.productId)
    if (product && product.status !== 'ACTIVE') add(`lines[${i}].productId`, 'Debe ser un producto o servicio activo del catálogo')
    if (line.lot && product?.tracking !== 'LOT') add(`lines[${i}].lot`, 'Este producto no se controla por lote')
  })
  // Like Billing Service: issuing requires stock for the sum of each product's lines.
  if (parsed.success && body.status === 'ISSUED') {
    if (input.issueDate > todayIso()) add('issueDate', DATE_IN_FUTURE)
    if (body.paymentCondition === 'CASH' && body.paymentMethod === undefined) add('paymentMethod', REQUIRED)
    for (const { path, message } of cashPaymentIssues(parsed.data)) add(path, message)
    const stocks = Object.fromEntries(input.lines.map((l) => {
      const product = findMockProduct(companyId, l.productId)
      return [l.productId, product?.type === 'PRODUCT' ? product.currentStock ?? null : null]
    }))
    input.lines.forEach((line, i) => {
      const problem = serialsError(line.serials, line.quantity, findMockProduct(companyId, line.productId)?.tracking === 'SERIAL',
        (serial) => (isInStock(companyId, line.productId, serial, input.warehouseId || defaultWarehouseOf(companyId)) ? null : notAvailable(serial)))
      if (problem) add(`lines[${i}].serials`, problem)
    })
    for (const { index, available } of linesOverStock(input.lines, stocks)) add(`lines[${index}].quantity`, insufficientStock(available))
  }
  if (errors.size > 0 || !parsed.success || !customer) return { errors: [...errors].map(([field, message]) => `${field}: ${message}`) }
  // Like Billing Service: the unit price is the catalog's, not the one the form sends.
  const request = toInvoiceRequest(parsed.data, body.status as InvoiceStatus)
  if (body.paymentMethod === undefined) delete request.paymentMethod
  const priced = {
    ...request,
    lines: request.lines.map((l) => ({ ...l, unitPrice: findMockProduct(companyId, l.productId)?.price ?? l.unitPrice })),
  }
  return { request: priced, customer }
}

/** Issuing takes the units out and starts their warranty. */
function sellSerials(companyId: number, invoice: Pick<Stored, 'id' | 'number' | 'request'>): void {
  const { status, lines, customerId, issueDate, warehouseId } = invoice.request
  if (status !== 'ISSUED') return
  for (const { productId, serials = [] } of lines) {
    const months = findMockProduct(companyId, productId)?.warrantyMonths
    moveMockSerials(companyId, productId, serials, -1, warehouseId ?? defaultWarehouseOf(companyId), {
      status: 'SOLD', saleId: invoice.id, saleNumber: invoice.number, customerId, warrantyUntil: months ? addMonths(issueDate, months) : null,
    })
  }
}
const addMonths = (date: string, months: number) => {
  const [year, month, day] = date.split('-').map(Number)
  const last = new Date(Date.UTC(year, month + months, 0)).getUTCDate()
  return new Date(Date.UTC(year, month - 1 + months, Math.min(day, last))).toISOString().slice(0, 10)
}

const pricesOf = (lines: readonly InvoiceLine[]) => Object.fromEntries(lines.map((l) => [l.productId, l.unitPrice]))

type DraftSource = Pick<InvoiceDetail, 'customerId' | 'customerName' | 'customerTaxId' | 'issueDate' | 'dueDate' | 'notes' | 'lines'> & Pick<CreateInvoiceRequest, 'incomeType'>

/** A draft with the lines and prices of another document; on credit if it carries a due date. */
function addDraft(companyId: number, source: DraftSource, origin: Pick<Stored, 'quote' | 'recurring'>): { id: string; number: string } {
  const current = companyStore(companyId)
  const now = new Date().toISOString()
  const draft: Stored = {
    id: crypto.randomUUID(), number: numberOf(current.nextNumber),
    request: {
      customerId: source.customerId, receiptType: source.customerTaxId ? 'CREDITO_FISCAL' : 'CONSUMIDOR_FINAL',
      paymentCondition: source.dueDate ? 'CREDIT' : 'CASH', issueDate: source.issueDate, status: 'DRAFT',
      ...(source.dueDate ? { dueDate: source.dueDate } : {}), ...(source.notes ? { notes: source.notes } : {}),
      incomeType: source.incomeType ?? 'OPERATIONS',
      lines: source.lines.map((l) => ({
        productId: l.productId, quantity: l.quantity, unitPrice: l.unitPrice, discountPercent: l.discountPercent, itbisRate: l.itbisRate,
        ...(l.itbisExempt ? { itbisExempt: true as const } : {}),
      })),
    },
    customerName: source.customerName, customerTaxId: source.customerTaxId,
    products: source.lines.map((l) => ({ name: l.productName, type: l.productType, unit: l.unit ?? undefined })),
    ncf: null, version: 0, createdAt: now, updatedAt: now, ...origin,
  }
  current.nextNumber += 1
  current.rows.push(draft)
  return { id: draft.id, number: draft.number }
}

export const createMockDraftFromQuote = (companyId: number, quote: QuoteDetail) =>
  addDraft(companyId, { ...quote, issueDate: todayIso(), dueDate: null }, {
    quote: { id: quote.id, number: quote.number, prices: pricesOf(quote.lines) },
  })

export const createMockDraftFromRecurring = (companyId: number, recurring: RecurringDetail, issueDate: string) =>
  addDraft(companyId, { ...recurring, issueDate, dueDate: recurring.creditDays ? addDays(issueDate, recurring.creditDays) : null }, {
    recurring: { id: recurring.id, prices: pricesOf(recurring.lines) },
  })

const invalid = (errors: readonly string[]) => respond(400, false, 'Error de validación', errors.join('; '))

/** Name and type of each line: from the product mock if it knows it; if not (real catalog), generic. */
const productsOf = (companyId: number, request: CreateInvoiceRequest) => request.lines.map((line) => {
  const product = findMockProduct(companyId, line.productId)
  return { name: product?.name ?? UNKNOWN_PRODUCT, type: product?.type ?? 'PRODUCT' as const, unit: product?.unit }
})

export function createInvoicesHandlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  const collection = `${apiBaseUrl}/companies/:companyId/invoices`
  return [
    http.get(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const errors: string[] = []
      const search = (url.searchParams.get('search') ?? '').trim()
      if (search.length > 100) errors.push('search: No debe superar 100 caracteres')
      const status = enumParam(url, 'status', STATUS_FILTERS, errors)
      const paymentCondition = enumParam(url, 'paymentCondition', PAYMENT_CONDITIONS, errors)
      const sort = enumParam(url, 'sort', ['-issueDate', 'issueDate'] as const, errors) ?? '-issueDate'
      const from = dateParam(url, 'from', errors)
      const to = dateParam(url, 'to', errors)
      if (from && to && isIsoDate(from) && isIsoDate(to) && from > to) errors.push('from: Debe ser anterior o igual a to')
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalid(errors)

      const matching = companyStore(companyId).rows.map((s) => toDetail(companyId, s)).filter((d) =>
        (!status || (status === 'DRAFT' ? d.status === 'DRAFT' : d.paymentStatus === status))
        && (!paymentCondition || d.paymentCondition === paymentCondition)
        && (!from || d.issueDate >= from) && (!to || d.issueDate <= to)
        && (!search || matches(d, search)))
      const direction = sort === '-issueDate' ? -1 : 1
      matching.sort((a, b) => direction * a.issueDate.localeCompare(b.issueDate) || b.number.localeCompare(a.number))
      return respond(200, true, 'Facturas obtenidas', {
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
      // The same key returns what was created the first time, without creating another invoice or using up another NCF.
      if (previous) return respond(201, true, 'Factura registrada correctamente', toDetail(companyId, previous))
      const result = validateInvoice(companyId, body)
      if ('errors' in result) return invalid(result.errors)
      if (result.request.status === 'ISSUED' && isExhausted(current, result.request.receiptType)) return exhausted()
      const now = new Date().toISOString()
      const created: Stored = {
        id: crypto.randomUUID(), number: numberOf(current.nextNumber), request: result.request,
        customerName: result.customer.fullName, customerTaxId: result.customer.taxId, products: productsOf(companyId, result.request),
        ncf: result.request.status === 'ISSUED' ? nextNcf(current, result.request.receiptType) : null,
        version: 0, createdAt: now, updatedAt: now,
      }
      current.nextNumber += 1
      current.rows.push(created)
      current.idempotency.set(key, created.id)
      sellSerials(companyId, created)
      return respond(201, true, 'Factura registrada correctamente', toDetail(companyId, created))
    }),
    // Without an invoice limit, like the backend without charging configured.
    http.get(`${collection}/usage`, () => respond(200, true, 'Consumo de facturas', { used: 0, max: null })),
    http.get(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = companyStore(companyId).rows.find((s) => s.id === params.id)
      return found ? respond(200, true, 'Factura obtenida', toDetail(companyId, found)) : respond(404, false, NOT_FOUND, null)
    }),
    http.get(`${collection}/:id/credit-notes`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = companyStore(companyId).rows.find((s) => s.id === params.id)
      return found ? respond(200, true, 'Notas de crédito obtenidas', found.creditNotes ?? []) : respond(404, false, NOT_FOUND, null)
    }),
    http.post(`${collection}/:id/credit-notes`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body = await request.json() as CreateCreditNoteRequest
      const current = companyStore(companyId)
      const found = current.rows.find((s) => s.id === params.id)
      if (!found) return respond(404, false, NOT_FOUND, null)
      if (body.invoiceVersion !== found.version) return maskedConflict()
      const invoice = toDetail(companyId, found)
      const notes = found.creditNotes ?? []
      const left = quantitiesLeft(invoice.lines, notes)
      const over = body.lines.findIndex((l) => Number(l.quantity) > Number(left[l.line]))
      if (over >= 0) return invalid([`lines[${over}].quantity: ${onlyLeft(left[body.lines[over].line])}`])
      const unsold = serialsLeft(invoice.lines, notes)
      // Without them, all the ones that are left: there is nothing to choose.
      const returned = (line: number) => {
        const input = body.lines.find((l) => l.line === line)
        return input ? input.serials ?? (input.quantity === left[line] ? unsold[line] : []) : []
      }
      const serialProblems = body.lines.flatMap(({ line, quantity }, i) => {
        const problem = serialsError(returned(line), quantity, invoice.lines[line].serials.length > 0, (serial) => (unsold[line].includes(serial) ? null : notInDocument(serial)))
        return problem ? [`lines[${i}].serials: ${problem}`] : []
      })
      if (serialProblems.length > 0) return invalid(serialProblems)
      const quantities = invoice.lines.map((_, i) => body.lines.find((l) => l.line === i)?.quantity ?? '')
      const { lines: credited, taxes, totals, refund } = creditPreview(invoice, left, quantities)
      if (refund !== '0.00' && !body.refundAccount) return invalid([`refundAccount: ${REQUIRED}`])
      current.creditNotes += 1
      const note: CreditNote = {
        id: crypto.randomUUID(), number: `NC-${String(current.creditNotes).padStart(6, '0')}`,
        ncf: `B04${String(current.creditNotes).padStart(8, '0')}`, invoiceId: found.id, invoiceNumber: found.number,
        invoiceNcf: found.ncf ?? '', customerName: found.customerName, customerTaxId: found.customerTaxId,
        issuerName: MOCK_ISSUER.name, issuerTaxId: MOCK_ISSUER.taxId, issuer: MOCK_ISSUER_DETAILS,
        itbisExcluded: excludesItbis(invoice), issueDate: todayIso(), reason: body.reason, restocked: body.restock,
        lines: invoice.lines.flatMap((line, i) => {
          const amounts = credited[i]
          return amounts ? [{ ...line, line: i, quantity: quantities[i], serials: returned(i), ...amounts }] : []
        }),
        totals, taxes, refunded: refund, refundMethod: body.refundMethod ?? null, refundAccount: body.refundAccount ?? null,
        refundReference: body.refundReference ?? null, createdBy: 'Ana Pérez', createdAt: new Date().toISOString(), electronic: null,
      }
      current.rows = current.rows.map((s) => (s === found ? { ...found, creditNotes: [...notes, note], version: found.version + 1 } : s))
      const warehouseId = invoice.warehouseId ?? defaultWarehouseOf(companyId)
      if (body.restock) note.lines.forEach((l) => moveMockSerials(companyId, invoice.lines[l.line].productId, l.serials, 1, warehouseId, { status: 'IN_STOCK', warehouseId }))
      return respond(201, true, 'Nota de crédito emitida', note)
    }),
    http.put(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { version, rest, errors } = splitVersion(await request.json().catch(() => null))
      const current = companyStore(companyId)
      const found = current.rows.find((s) => s.id === params.id)
      if (!found) return respond(404, false, NOT_FOUND, null)
      const result = validateInvoice(companyId, rest)
      if ('errors' in result) return invalid([...result.errors, ...errors])
      if (errors.length > 0) return invalid(errors)
      // An issued invoice is immutable; a draft is only edited with its current version.
      if (found.request.status === 'ISSUED' || version !== found.version) return maskedConflict()
      if (result.request.status === 'ISSUED' && isExhausted(current, result.request.receiptType)) return exhausted()
      // What was agreed is respected even if the catalog has changed.
      const saved = {
        ...result.request, lines: result.request.lines.map((l) => ({ ...l, unitPrice: (found.quote ?? found.recurring)?.prices[l.productId] ?? l.unitPrice })),
      }
      const updated: Stored = {
        ...found, request: saved, customerName: result.customer.fullName, customerTaxId: result.customer.taxId,
        products: productsOf(companyId, result.request),
        ncf: result.request.status === 'ISSUED' ? nextNcf(current, result.request.receiptType) : null,
        version: found.version + 1, updatedAt: new Date().toISOString(),
      }
      current.rows = current.rows.map((s) => (s === found ? updated : s))
      sellSerials(companyId, updated)
      return respond(200, true, 'Factura actualizada correctamente', toDetail(companyId, updated))
    }),
  ]
}
