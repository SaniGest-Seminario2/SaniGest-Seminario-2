import { delay, http } from 'msw'
import {
  creditPreview, excludesItbis, quantitiesLeft, onlyLeft, serialsLeft, type CreateCreditNoteRequest, type CreditNote,
} from '@/services/invoices/creditNotes'
import { agreedPrices, toInvoiceRequest } from '@/services/invoices/invoiceMappers'
import { OWN_UNIT_FACTOR, ownUnitQuantity, priceOfUnit, toOwnUnit } from '@/services/products/units'
import { translator } from '@/shared/i18n'
import { EXEMPT, invoiceSchema, type InvoiceFormValues } from '@/schemas/invoices'
import { NCF_SERIES, PAYMENT_CONDITIONS, type PaymentStatus, type ReceiptType } from '@/types/documents'
import {
  STATUS_FILTERS, type CreateInvoiceRequest, type CustomerPricesQuery, type InvoiceDetail, type InvoiceLine, type InvoiceLineInput, type InvoiceStatus, type InvoiceSummary,
  type InvoicesTotals, type IssuerDetails,
} from '@/types/invoices'
import {
  CASH_PAYMENT_FIELDS, cashPaymentIssues, ONLY_CASH, type CashPaymentValues,
} from '@/services/shared-ledger/cashPayment'
import { addedTaxesFormValues, NO_ADDED_TAXES, withTaxes } from '@/services/shared-ledger/addedTaxes'
import type { AddedTaxes } from '@/types/sharedLedger'
import type { QuoteDetail } from '@/types/quotes'
import type { RecurringDetail } from '@/types/recurringInvoices'
import type { ProductType, ProductUnit } from '@/types/products'
import { apiBaseUrl } from '@/shared/config/env'
import { DATE_IN_FUTURE } from '@/shared/forms/decimalFields'
import { REQUIRED } from '@/shared/forms/fieldSchemas'
import { addDays, todayIso, isIsoDate } from '@/shared/lib/businessDate'
import { toApiPath } from '@/errors/fieldPaths'
import { addMoney, calculateLineAmounts, halfOf, subtractMoney, sumAmounts } from '@/shared/lib/decimal'
import { QUANTITY_MAX_DECIMALS } from '@/shared/lib/quantity'
import { findMockCustomer } from './customers'
import { insufficientStock, linesOverStock } from '@/services/invoices/stockAvailability'
import { findMockListPrices, pricedLine } from './priceLists'
import { defaultWarehouseOf, findMockProduct, findMockUnit, moveMockSerials } from './products'
import { isInStock, notAvailable, notInDocument, serialsError } from './serials'
import {
  companyOf, dateParam, enumParam, normalizeText, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respondWith, splitVersion,
} from './mockSupport'

/**
 * Simulated invoicing backend, faithful to the official contract: for the tests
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
const server = translator('server')
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const FIELDS = ['customerId', 'receiptType', 'paymentCondition', 'issueDate', 'dueDate', ...CASH_PAYMENT_FIELDS, 'notes', 'status', 'lines', 'incomeType', 'taxes', 'warehouseId']
const TEXT_FIELDS = FIELDS.filter((field) => field !== 'lines' && field !== 'taxes')
const LINE_FIELDS = ['productId', 'unit', 'quantity', 'unitPrice', 'manualPrice', 'discountPercent', 'itbisRate', 'itbisExempt', 'lot', 'serials']

type StoredInvoice = {
  id: string
  number: string
  request: CreateInvoiceRequest
  customerName: string
  customerTaxId: string | null
  /** Name and type of each line, stored when writing. */
  products: { name: string; type: ProductType; unit?: ProductUnit; unitFactor?: string; originalPrice?: string | null; list?: Pick<InvoiceLine, 'priceListId' | 'priceListName'> }[]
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
  rows: StoredInvoice[]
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
  const createLine = (product: number, quantity: string, discountPercent = '0.00', itbisRate = '18.00', exempt = false) => ({
    productId: productIdOf(companyId, product), quantity, unitPrice: SEED_PRODUCTS[product].price, discountPercent, itbisRate,
    ...(exempt ? { itbisExempt: true as const } : {}),
  })
  const createBase = (index: number, customer: number, receiptType: ReceiptType, credit: boolean, status: InvoiceStatus = 'ISSUED') => {
    const issueDate = new Date(SEED_BASE_TIME + index * 3 * DAY_MS).toISOString().slice(0, 10)
    const dueDate = new Date(SEED_BASE_TIME + (index * 3 + 30) * DAY_MS).toISOString().slice(0, 10)
    return {
      customerId: customerIdOf(companyId, customer), receiptType, issueDate, status,
      paymentCondition: credit ? 'CREDIT' as const : 'CASH' as const, ...(credit ? { dueDate } : {}),
    }
  }
  return [
    { request: { ...createBase(0, 0, 'CREDITO_FISCAL', false), lines: [createLine(0, '1')] } },
    { request: { ...createBase(1, 1, 'CREDITO_FISCAL', true), lines: [createLine(3, '10'), createLine(4, '2', '5.00')], notes: 'Entrega en la oficina principal.' } },
    { request: { ...createBase(2, 2, 'CONSUMIDOR_FINAL', false), lines: [createLine(3, '2')] } },
    { request: { ...createBase(3, 3, 'CONSUMIDOR_FINAL', true), lines: [createLine(2, '3')] }, partial: true },
    { request: { ...createBase(4, 4, 'CREDITO_FISCAL', false), lines: [createLine(5, '1', '10.00')] } },
    { request: { ...createBase(5, 0, 'CREDITO_FISCAL', true), lines: [createLine(1, '1')] } },
    { request: { ...createBase(6, 2, 'CONSUMIDOR_FINAL', false), lines: [createLine(3, '5'), createLine(2, '1', '0.00', '0.00', true)] } },
    { request: { ...createBase(7, 1, 'CREDITO_FISCAL', false), lines: [createLine(2, '12', '15.00')] } },
    { request: { ...createBase(8, 5, 'CONSUMIDOR_FINAL', true), lines: [createLine(4, '4')] } },
    { request: { ...createBase(9, 4, 'CREDITO_FISCAL', true), lines: [createLine(3, '50', '0.00', '16.00')] } },
    { request: { ...createBase(10, 0, 'CREDITO_FISCAL', true, 'DRAFT'), lines: [createLine(0, '2')] } },
    { request: { ...createBase(11, 2, 'CONSUMIDOR_FINAL', false, 'DRAFT'), lines: [createLine(3, '3')] } },
  ]
}

const numberOf = (count: number) => `FAC-${String(count).padStart(6, '0')}`

/** Assigns the next NCF of the receipt's series: `B01`, `B02`, `B14` or `B15` plus 8 digits. */
function nextNcf(current: CompanyStore, receiptType: ReceiptType): string {
  current.ncf[receiptType] += 1
  return `${NCF_SERIES[receiptType]}${String(current.ncf[receiptType]).padStart(8, '0')}`
}

function seedStore(companyId: number): CompanyStore {
  const current: CompanyStore = {
    rows: [], nextNumber: 1, ncf: { CREDITO_FISCAL: 0, CONSUMIDOR_FINAL: 0, REGIMEN_ESPECIAL: 0, GUBERNAMENTAL: 0 }, ncfRangeEnd: {}, idempotency: new Map(), creditNotes: 0,
  }
  seedRows(companyId).forEach(({ request, partial }, index) => {
    const at = new Date(SEED_BASE_TIME + index * 3 * DAY_MS).toISOString()
    const customer = findMockCustomer(companyId, request.customerId)
    const stored: StoredInvoice = {
      id: `00000000-0000-4000-c000-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`,
      number: numberOf(current.nextNumber), request,
      customerName: customer?.fullName ?? 'Cliente', customerTaxId: customer?.taxId ?? null,
      products: request.lines.map((line) => SEED_PRODUCTS[Number(line.productId.slice(-8))]),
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
    current = seedStore(companyId)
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

const exhaustedResponse = () => invalidResponse([`receiptType: ${NCF_EXHAUSTED}`])

// === Derived responses ===

/** Who issues the sample invoices. */
export const MOCK_ISSUER = { name: 'Ferretería Central', taxId: '131000009' }
export const MOCK_ISSUER_DETAILS: IssuerDetails = {
  legalName: 'Ferretería Central SRL', address: 'Av. Duarte 10', municipality: 'Santiago de los Caballeros', province: 'Santiago', email: 'ventas@central.example',
}

function toDetail(companyId: number, stored: StoredInvoice): InvoiceDetail {
  const level = stored.request
  const lines: InvoiceLine[] = level.lines.map((input, index) => {
    const line = { ...input, discountPercent: input.discountPercent ?? '0.00' }
    return {
      serials: line.serials ?? [], productId: line.productId, productName: stored.products[index]?.name ?? UNKNOWN_PRODUCT, productType: stored.products[index]?.type ?? 'PRODUCT',
      unit: stored.products[index]?.unit ?? null, unitFactor: stored.products[index]?.unitFactor ?? OWN_UNIT_FACTOR,
      quantity: line.quantity, unitPrice: line.unitPrice, discountPercent: line.discountPercent, itbisRate: line.itbisRate,
      itbisExempt: line.itbisExempt === true, lot: line.lot ?? null,
      priceListId: stored.products[index]?.list?.priceListId ?? null, priceListName: stored.products[index]?.list?.priceListName ?? null,
      originalPrice: stored.products[index]?.originalPrice ?? null,
      ...calculateLineAmounts(line),
    }
  })
  const taxes = { ...NO_ADDED_TAXES, ...level.taxes }
  const totals = withTaxes(sumAmounts(lines), taxes)
  const issued = level.status === 'ISSUED'
  // When issuing: cash ends up collected (balance 0) and credit, outstanding for the total.
  const notes = stored.creditNotes ?? []
  const credited = addMoney(...notes.map((note) => note.totals.total))
  const initial = !issued ? '0.00' : stored.balanceOverride ?? (level.paymentCondition === 'CREDIT' ? totals.total : '0.00')
  // A note lowers the balance first; the rest was returned.
  const balance = subtractMoney(initial, subtractMoney(credited, addMoney(...notes.map((note) => note.refunded))))
  let paymentStatus: PaymentStatus | null = null
  if (issued) paymentStatus = balance === '0.00' ? 'PAID' : balance === subtractMoney(totals.total, credited) ? 'PENDING' : 'PARTIAL'
  return {
    id: stored.id, companyId, number: stored.number, status: level.status, receiptType: level.receiptType, ncf: stored.ncf,
    customerId: level.customerId, customerName: stored.customerName, customerTaxId: stored.customerTaxId,
    issuerName: issued ? MOCK_ISSUER.name : null, issuerTaxId: issued ? MOCK_ISSUER.taxId : null,
    issuer: issued ? MOCK_ISSUER_DETAILS : null, ncfExpiresOn: issued && level.receiptType !== 'CONSUMIDOR_FINAL' ? '2027-12-31' : null,
    paymentCondition: level.paymentCondition, issueDate: level.issueDate, dueDate: level.dueDate ?? null, notes: level.notes ?? null,
    paymentMethod: level.paymentMethod ?? null, paymentAccount: level.paymentAccount ?? null, paymentReference: level.paymentReference ?? null,
    lines, incomeType: level.incomeType ?? 'OPERATIONS', taxes, totals, balance, paymentStatus, version: stored.version, createdAt: stored.createdAt, updatedAt: stored.updatedAt,
    credited, isrWithheld: '0.00', itbisWithheld: '0.00', electronic: null,
    quote: stored.quote ? { id: stored.quote.id, number: stored.quote.number } : null, recurringInvoiceId: stored.recurring?.id ?? null, warehouseId: level.warehouseId ?? null,
  }
}

const toSummary = (invoiceDetail: InvoiceDetail): InvoiceSummary => ({
  id: invoiceDetail.id, number: invoiceDetail.number, customerId: invoiceDetail.customerId, customerName: invoiceDetail.customerName, issueDate: invoiceDetail.issueDate, dueDate: invoiceDetail.dueDate,
  paymentCondition: invoiceDetail.paymentCondition, total: invoiceDetail.totals.total, balance: invoiceDetail.balance, paymentStatus: invoiceDetail.paymentStatus, status: invoiceDetail.status,
  credited: invoiceDetail.credited, electronicStatus: invoiceDetail.electronic?.status ?? null,
})

/** Without drafts and net of credit notes. */
function totalsOf(rows: readonly InvoiceDetail[]): InvoicesTotals {
  const issued = rows.filter((detail) => detail.status === 'ISSUED')
  const invoiced = addMoney(...issued.map((receivedInvoice) => subtractMoney(receivedInvoice.totals.total, receivedInvoice.credited)))
  const outstanding = addMoney(...issued.map((receivedInvoice) => receivedInvoice.balance))
  return { invoiced, collected: subtractMoney(invoiced, outstanding), outstanding, count: issued.length }
}

const matchesSearch = (invoiceDetail: InvoiceDetail, search: string) =>
  [invoiceDetail.number, invoiceDetail.ncf, invoiceDetail.customerName].some((value) => value != null && normalizeText(value).includes(normalizeText(search)))

// === Validation ===

/** Errors `field: message` (one per field, paths like `lines[0].quantity`) or the normalized body and the customer. */
export function validateInvoice(companyId: number, raw: unknown):
  { errors: string[] } | { request: CreateInvoiceRequest; customer: { fullName: string; taxId: string | null } } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { errors: ['body: Debe ser un objeto JSON'] }
  const body = raw as Record<string, unknown>
  const errors = new Map<string, string>()
  const addProblem = (field: string, message: string) => { if (!errors.has(field)) errors.set(field, message) }
  const textOf = (value: unknown) => (typeof value === 'string' ? value : '')

  // Includes `ncf`: the server assigns the tax number, the client never sends it.
  for (const key of Object.keys(body)) if (!FIELDS.includes(key)) addProblem(key, NOT_ALLOWED)
  for (const key of TEXT_FIELDS) if (body[key] !== undefined && typeof body[key] !== 'string') addProblem(key, 'Debe ser texto')
  if (body.status !== 'DRAFT' && body.status !== 'ISSUED') addProblem('status', 'Valor no permitido. Valores: DRAFT, ISSUED')
  if (body.paymentCondition === 'CASH' && body.dueDate !== undefined) addProblem('dueDate', 'Solo aplica con pago a crédito')
  if (body.paymentCondition === 'CREDIT') for (const key of CASH_PAYMENT_FIELDS) if (body[key] !== undefined) addProblem(key, ONLY_CASH)
  if (body.paymentAccount !== undefined && !UUID.test(textOf(body.paymentAccount))) addProblem('paymentAccount', 'Debe ser un UUID')

  if (body.lines !== undefined && !Array.isArray(body.lines)) addProblem('lines', 'Debe ser una lista')
  const rawLines = (Array.isArray(body.lines) ? body.lines : []).map((line, index) => {
    if (line === null || typeof line !== 'object' || Array.isArray(line)) {
      addProblem(`lines[${index}]`, 'Debe ser un objeto')
      return {} as Record<string, unknown>
    }
    const lineBody = line as Record<string, unknown>
    for (const key of Object.keys(lineBody)) if (!LINE_FIELDS.includes(key)) addProblem(`lines[${index}].${key}`, NOT_ALLOWED)
    if (lineBody.itbisExempt !== undefined && typeof lineBody.itbisExempt !== 'boolean') addProblem(`lines[${index}].itbisExempt`, 'Debe ser booleano')
    if (lineBody.itbisExempt === true && lineBody.itbisRate !== '0.00') addProblem(`lines[${index}].itbisRate`, EXEMPT_RATE)
    return lineBody
  })

  const taxes = (body.taxes && typeof body.taxes === 'object' ? body.taxes : {}) as Partial<AddedTaxes>
  for (const key of Object.keys(taxes)) if (!(key in NO_ADDED_TAXES)) addProblem(`taxes.${key}`, NOT_ALLOWED)

  const customerId = textOf(body.customerId)
  const customer = customerId ? findMockCustomer(companyId, customerId) : null
  if (customerId && !customer) addProblem('customerId', 'Debe ser un cliente de la empresa')
  else if (customer && customer.status !== 'ACTIVE') addProblem('customerId', 'El cliente no está activo')

  const input: InvoiceFormValues = {
    customerId,
    // An unknown customer already has its error: the tax credit one is not added.
    customerTaxId: customer ? customer.taxId ?? '' : '-',
    receiptType: textOf(body.receiptType) as InvoiceFormValues['receiptType'],
    paymentCondition: textOf(body.paymentCondition) as InvoiceFormValues['paymentCondition'],
    issueDate: textOf(body.issueDate), dueDate: textOf(body.dueDate), notes: textOf(body.notes),
    // A draft may not carry the payment method: the form's schema always has one.
    paymentMethod: (body.paymentMethod === undefined ? 'CASH' : textOf(body.paymentMethod)) as CashPaymentValues['paymentMethod'],
    paymentAccount: textOf(body.paymentAccount), paymentReference: textOf(body.paymentReference),
    incomeType: (body.incomeType ?? 'OPERATIONS') as InvoiceFormValues['incomeType'],
    taxes: { ...addedTaxesFormValues({ ...NO_ADDED_TAXES, ...taxes }), added: true },
    warehouseId: textOf(body.warehouseId),
    lines: rawLines.map((rawLine) => ({
      productId: textOf(rawLine.productId), unit: textOf(rawLine.unit),
      unitFactor: findMockUnit(companyId, textOf(rawLine.productId), textOf(rawLine.unit), 'forSale')?.unitFactor, quantity: textOf(rawLine.quantity), unitPrice: textOf(rawLine.unitPrice), manualPrice: rawLine.manualPrice === true,
      discountPercent: rawLine.discountPercent === undefined ? '0' : textOf(rawLine.discountPercent),
      itbis: rawLine.itbisExempt === true ? EXEMPT : textOf(rawLine.itbisRate), lot: textOf(rawLine.lot),
      serials: Array.isArray(rawLine.serials) ? rawLine.serials.map(String) : [],
    })),
  }
  const parsed = invoiceSchema(QUANTITY_MAX_DECIMALS).safeParse(input)
  // The form's `itbis` field is `itbisRate` in the contract.
  for (const issue of parsed.error?.issues ?? []) addProblem(toApiPath(issue.path).replace(/\.itbis$/, '.itbisRate').replace('taxes.added', 'taxes') || 'body', issue.message)

  input.lines.forEach((line, index) => {
    const product = findMockProduct(companyId, line.productId)
    if (product && product.status !== 'ACTIVE') addProblem(`lines[${index}].productId`, 'Debe ser un producto o servicio activo del catálogo')
    if (line.unitFactor === undefined) addProblem(`lines[${index}].unit`, server('unitNotSold'))
    if (line.lot && product?.tracking !== 'LOT') addProblem(`lines[${index}].lot`, 'Este producto no se controla por lote')
  })
  // Like Billing Service: issuing requires stock for the sum of each product's lines.
  if (parsed.success && body.status === 'ISSUED') {
    if (input.issueDate > todayIso()) addProblem('issueDate', DATE_IN_FUTURE)
    if (body.paymentCondition === 'CASH' && body.paymentMethod === undefined) addProblem('paymentMethod', REQUIRED)
    for (const { path, message } of cashPaymentIssues(parsed.data)) addProblem(path, message)
    const stocks = Object.fromEntries(input.lines.map((line) => {
      const product = findMockProduct(companyId, line.productId)
      return [line.productId, product?.type === 'PRODUCT' ? product.currentStock ?? null : null]
    }))
    input.lines.forEach((line, index) => {
      const problem = serialsError(line.serials, ownUnitQuantity(line) ?? line.quantity, findMockProduct(companyId, line.productId)?.tracking === 'SERIAL',
        (serial) => (isInStock(companyId, line.productId, serial, input.warehouseId || defaultWarehouseOf(companyId)) ? null : notAvailable(serial)))
      if (problem) addProblem(`lines[${index}].serials`, problem)
    })
    for (const { index, available } of linesOverStock(input.lines, stocks)) addProblem(`lines[${index}].quantity`, insufficientStock(available))
  }
  if (errors.size > 0 || !parsed.success || !customer) return { errors: [...errors].map(([field, message]) => `${field}: ${message}`) }
  // Like Billing Service: the unit price is the one of the customer's list or the catalog's, not the one the form sends.
  const request = toInvoiceRequest(parsed.data, body.status as InvoiceStatus)
  if (body.paymentMethod === undefined) delete request.paymentMethod
  return { request: { ...request, lines: request.lines.map((line) => pricedLine(line, normalPrice(companyId, request, line))) }, customer }
}

const listPriceOf = (companyId: number, request: CreateInvoiceRequest, { productId }: InvoiceLineInput) =>
  findMockListPrices(companyId, { ...request, date: request.issueDate }).find((price) => price.productId === productId)

/** Price of the line's unit in the lists or the catalog. */
function normalPrice(companyId: number, request: CreateInvoiceRequest, line: InvoiceLineInput): string | undefined {
  const ownPrice = listPriceOf(companyId, request, line)?.unitPrice ?? findMockProduct(companyId, line.productId)?.price
  return ownPrice && priceOfUnit(ownPrice, findMockUnit(companyId, line.productId, line.unit, 'forSale')?.unitFactor)
}

/** Issuing takes the units out and starts their warranty. */
function sellSerials(companyId: number, invoice: Pick<StoredInvoice, 'id' | 'number' | 'request'>): void {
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

type DraftSource = Pick<InvoiceDetail, 'customerId' | 'customerName' | 'customerTaxId' | 'issueDate' | 'dueDate' | 'notes' | 'lines'> & Pick<CreateInvoiceRequest, 'incomeType'>

/** A draft with the lines and prices of another document; on credit if it carries a due date. */
function addDraft(companyId: number, source: DraftSource, origin: Pick<StoredInvoice, 'quote' | 'recurring'>): { id: string; number: string } {
  const current = companyStore(companyId)
  const now = new Date().toISOString()
  const draft: StoredInvoice = {
    id: crypto.randomUUID(), number: numberOf(current.nextNumber),
    request: {
      customerId: source.customerId, receiptType: source.customerTaxId ? 'CREDITO_FISCAL' : 'CONSUMIDOR_FINAL',
      paymentCondition: source.dueDate ? 'CREDIT' : 'CASH', issueDate: source.issueDate, status: 'DRAFT',
      ...(source.dueDate ? { dueDate: source.dueDate } : {}), ...(source.notes ? { notes: source.notes } : {}),
      incomeType: source.incomeType ?? 'OPERATIONS',
      lines: source.lines.map((line) => ({
        productId: line.productId, ...(line.unit ? { unit: line.unit } : {}), quantity: line.quantity, unitPrice: line.unitPrice, discountPercent: line.discountPercent, itbisRate: line.itbisRate,
        ...(line.itbisExempt ? { itbisExempt: true as const } : {}), ...(line.originalPrice ? { manualPrice: true as const } : {}),
      })),
    },
    customerName: source.customerName, customerTaxId: source.customerTaxId,
    products: source.lines.map((line) => ({ name: line.productName, type: line.productType, unit: line.unit ?? undefined, unitFactor: line.unitFactor, originalPrice: line.originalPrice, list: line })),
    ncf: null, version: 0, createdAt: now, updatedAt: now, ...origin,
  }
  current.nextNumber += 1
  current.rows.push(draft)
  return { id: draft.id, number: draft.number }
}

export const createMockDraftFromQuote = (companyId: number, quote: QuoteDetail) =>
  addDraft(companyId, { ...quote, issueDate: todayIso(), dueDate: null }, {
    quote: { id: quote.id, number: quote.number, prices: agreedPrices(quote.lines) },
  })

export const createMockDraftFromRecurring = (companyId: number, recurring: RecurringDetail, issueDate: string) =>
  addDraft(companyId, { ...recurring, issueDate, dueDate: recurring.creditDays ? addDays(issueDate, recurring.creditDays) : null }, {
    recurring: { id: recurring.id, prices: agreedPrices(recurring.lines) },
  })

const invalidResponse = (errors: readonly string[]) => respondWith(400, false, 'Error de validación', errors.join('; '))

/** Name, type and origin of the price of each line: from the product mock if it knows it; if not (real catalog), generic. */
const productsOf = (companyId: number, request: CreateInvoiceRequest) => request.lines.map((line) => {
  const product = findMockProduct(companyId, line.productId)
  const list = listPriceOf(companyId, request, line)
  const unit = findMockUnit(companyId, line.productId, line.unit, 'forSale')
  return {
    name: product?.name ?? UNKNOWN_PRODUCT, type: product?.type ?? 'PRODUCT' as const, ...unit, unit: unit?.unit, list: line.manualPrice ? undefined : list,
    originalPrice: line.manualPrice ? normalPrice(companyId, request, line) : null,
  }
})

export function createInvoicesHandlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  const collection = `${apiBaseUrl}/companies/:companyId/invoices`
  return [
    http.post(`${collection}/prices`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      return respondWith(200, true, 'Precios obtenidos', findMockListPrices(companyId, await request.json() as Omit<CustomerPricesQuery, 'companyId'>))
    }),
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
      if (errors.length > 0) return invalidResponse(errors)

      const matching = companyStore(companyId).rows.map((row) => toDetail(companyId, row)).filter((receivedInvoice) =>
        (!status || (status === 'DRAFT' ? receivedInvoice.status === 'DRAFT' : receivedInvoice.paymentStatus === status))
        && (!paymentCondition || receivedInvoice.paymentCondition === paymentCondition)
        && (!from || receivedInvoice.issueDate >= from) && (!to || receivedInvoice.issueDate <= to)
        && (!search || matchesSearch(receivedInvoice, search)))
      const direction = sort === '-issueDate' ? -1 : 1
      matching.sort((left, right) => direction * left.issueDate.localeCompare(right.issueDate) || right.number.localeCompare(left.number))
      return respondWith(200, true, 'Facturas obtenidas', {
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
      const previous = repeated && current.rows.find((row) => row.id === repeated)
      // The same key returns what was created the first time, without creating another invoice or using up another NCF.
      if (previous) return respondWith(201, true, 'Factura registrada correctamente', toDetail(companyId, previous))
      const result = validateInvoice(companyId, body)
      if ('errors' in result) return invalidResponse(result.errors)
      if (result.request.status === 'ISSUED' && isExhausted(current, result.request.receiptType)) return exhaustedResponse()
      const now = new Date().toISOString()
      const created: StoredInvoice = {
        id: crypto.randomUUID(), number: numberOf(current.nextNumber), request: result.request,
        customerName: result.customer.fullName, customerTaxId: result.customer.taxId, products: productsOf(companyId, result.request),
        ncf: result.request.status === 'ISSUED' ? nextNcf(current, result.request.receiptType) : null,
        version: 0, createdAt: now, updatedAt: now,
      }
      current.nextNumber += 1
      current.rows.push(created)
      current.idempotency.set(key, created.id)
      sellSerials(companyId, created)
      return respondWith(201, true, 'Factura registrada correctamente', toDetail(companyId, created))
    }),
    // Without an invoice limit, like the backend without charging configured.
    http.get(`${collection}/usage`, () => respondWith(200, true, 'Consumo de facturas', { used: 0, max: null })),
    http.get(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = companyStore(companyId).rows.find((row) => row.id === params.id)
      return found ? respondWith(200, true, 'Factura obtenida', toDetail(companyId, found)) : respondWith(404, false, NOT_FOUND, null)
    }),
    http.get(`${collection}/:id/credit-notes`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = companyStore(companyId).rows.find((row) => row.id === params.id)
      return found ? respondWith(200, true, 'Notas de crédito obtenidas', found.creditNotes ?? []) : respondWith(404, false, NOT_FOUND, null)
    }),
    http.post(`${collection}/:id/credit-notes`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body = await request.json() as CreateCreditNoteRequest
      const current = companyStore(companyId)
      const found = current.rows.find((row) => row.id === params.id)
      if (!found) return respondWith(404, false, NOT_FOUND, null)
      if (body.invoiceVersion !== found.version) return maskedConflict()
      const invoice = toDetail(companyId, found)
      const notes = found.creditNotes ?? []
      const left = quantitiesLeft(invoice.lines, notes)
      const over = body.lines.findIndex((line) => Number(line.quantity) > Number(left[line.line]))
      if (over >= 0) return invalidResponse([`lines[${over}].quantity: ${onlyLeft(left[body.lines[over].line])}`])
      const unsold = serialsLeft(invoice.lines, notes)
      // Without them, all the ones that are left: there is nothing to choose.
      const returnedSerials = (line: number) => {
        const input = body.lines.find((creditedLine) => creditedLine.line === line)
        return input ? input.serials ?? (input.quantity === left[line] ? unsold[line] : []) : []
      }
      const serialProblems = body.lines.flatMap(({ line, quantity }, index) => {
        const problem = serialsError(returnedSerials(line), toOwnUnit(quantity, invoice.lines[line].unitFactor), invoice.lines[line].serials.length > 0, (serial) => (unsold[line].includes(serial) ? null : notInDocument(serial)))
        return problem ? [`lines[${index}].serials: ${problem}`] : []
      })
      if (serialProblems.length > 0) return invalidResponse(serialProblems)
      const quantities = invoice.lines.map((_, index) => body.lines.find((line) => line.line === index)?.quantity ?? '')
      const { lines: credited, taxes, totals, refund } = creditPreview(invoice, left, quantities)
      if (refund !== '0.00' && !body.refundAccount) return invalidResponse([`refundAccount: ${REQUIRED}`])
      current.creditNotes += 1
      const note: CreditNote = {
        id: crypto.randomUUID(), number: `NC-${String(current.creditNotes).padStart(6, '0')}`,
        ncf: `B04${String(current.creditNotes).padStart(8, '0')}`, invoiceId: found.id, invoiceNumber: found.number,
        invoiceNcf: found.ncf ?? '', customerName: found.customerName, customerTaxId: found.customerTaxId,
        issuerName: MOCK_ISSUER.name, issuerTaxId: MOCK_ISSUER.taxId, issuer: MOCK_ISSUER_DETAILS,
        itbisExcluded: excludesItbis(invoice), issueDate: todayIso(), reason: body.reason, restocked: body.restock,
        lines: invoice.lines.flatMap((line, index) => {
          const amounts = credited[index]
          return amounts ? [{ ...line, line: index, quantity: quantities[index], serials: returnedSerials(index), ...amounts }] : []
        }),
        totals, taxes, refunded: refund, refundMethod: body.refundMethod ?? null, refundAccount: body.refundAccount ?? null,
        refundReference: body.refundReference ?? null, createdBy: 'Ana Pérez', createdAt: new Date().toISOString(), electronic: null,
      }
      current.rows = current.rows.map((row) => (row === found ? { ...found, creditNotes: [...notes, note], version: found.version + 1 } : row))
      const warehouseId = invoice.warehouseId ?? defaultWarehouseOf(companyId)
      if (body.restock) note.lines.forEach((line) => moveMockSerials(companyId, invoice.lines[line.line].productId, line.serials, 1, warehouseId, { status: 'IN_STOCK', warehouseId }))
      return respondWith(201, true, 'Nota de crédito emitida', note)
    }),
    http.put(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { version, rest, errors } = splitVersion(await request.json().catch(() => null))
      const current = companyStore(companyId)
      const found = current.rows.find((row) => row.id === params.id)
      if (!found) return respondWith(404, false, NOT_FOUND, null)
      const result = validateInvoice(companyId, rest)
      if ('errors' in result) return invalidResponse([...result.errors, ...errors])
      if (errors.length > 0) return invalidResponse(errors)
      // An issued invoice is immutable; a draft is only edited with its current version.
      if (found.request.status === 'ISSUED' || version !== found.version) return maskedConflict()
      if (result.request.status === 'ISSUED' && isExhausted(current, result.request.receiptType)) return exhaustedResponse()
      // What was agreed is respected even if the catalog has changed.
      const saved = {
        ...result.request, lines: result.request.lines.map((line) => ({ ...line, unitPrice: (found.quote ?? found.recurring)?.prices[line.productId] ?? line.unitPrice })),
      }
      const updated: StoredInvoice = {
        ...found, request: saved, customerName: result.customer.fullName, customerTaxId: result.customer.taxId,
        products: productsOf(companyId, result.request),
        ncf: result.request.status === 'ISSUED' ? nextNcf(current, result.request.receiptType) : null,
        version: found.version + 1, updatedAt: new Date().toISOString(),
      }
      current.rows = current.rows.map((row) => (row === found ? updated : row))
      sellSerials(companyId, updated)
      return respondWith(200, true, 'Factura actualizada correctamente', toDetail(companyId, updated))
    }),
  ]
}
