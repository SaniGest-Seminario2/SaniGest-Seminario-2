import { delay, http } from 'msw'
import { AMOUNT_OVER_BALANCE } from '@/schemas/sharedLedger'
import { supplierPaymentSchema, toSupplierPaymentRequest } from '@/schemas/payables'
import type {
  CreateSupplierPaymentRequest, CreateSupplierPaymentResponse, OpeningPayable, PayableDetail, PayableSummary, PayablesTotals, PaymentStatus,
  PurchaseType, SupplierPayment, Withholdable,
} from '@/types/payables'
import { PURCHASE_TYPES } from '@/types/documents'
import { agingOf, AGING_SUMMARY_FIELD, daysOverdue, hasBalance, isOverdue } from '@/services/shared-ledger/aging'
import { OPENING_BALANCE } from '@/services/shared-ledger/openingBalance'
import { AGING_BUCKETS, PAYMENT_METHODS, SORTS, STATUS_FILTERS, type PaymentMethod } from '@/types/sharedLedger'
import { apiBaseUrl } from '@/shared/config/env'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { addMoney, fromCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import { openingBalanceHandlers, removeOpening } from './openingBalances'
import { findMockSupplier, mockSuppliers } from './suppliers'
import { mockWithhold, withholdingRatesHandler, withholdingValuesOf } from './withholding'
import { companyOf, dateParam, enumParam, normalizeText, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respondWith } from './mockSupport'

/**
 * Simulated accounts payable and supplier payments backend (contract proposed in
 * src/apis/payables/contract.md): for the tests (MSW in Node) and, with VITE_MOCK_PAYABLES, in the browser.
 *
 * It is **standalone**, as the accounts receivable one was: purchasing-service does not move `balance` or
 * `paymentStatus` yet, so it uses its own purchases (`CMP-9xxxxx`, which do not exist in `/purchases`) and the
 * suppliers of the supplier mock. The payments recalculate the balance and the status in memory, with the contract's
 * validations: amount > balance, reference according to the method, dates, masked 409 (purchase already paid or old
 * `purchaseVersion`) and idempotency by `Idempotency-Key`. It also stores a cash purchase and a draft: they are not
 * payables (404).
 *
 * "Today" comes from `now` (injectable): the sample data is dated relative to it and `daysOverdue`, the aging and
 * `OVERDUE` are calculated with it, so that the tests are deterministic.
 */

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const PAYMENT_FIELDS = ['amount', 'paymentDate', 'method', 'account', 'reference', 'notes', 'purchaseVersion', 'withholding']
export const MOCK_USER = 'Usuario de prueba'

type StoredPayable = {
  purchaseId: string
  purchaseNumber: string
  type: PurchaseType
  concept: string
  lineCount: number
  supplierId: string
  supplierName: string
  supplierInvoiceNumber: string | null
  ncf: string | null
  documentDate: string
  dueDate: string
  total: string
  payments: SupplierPayment[]
  purchaseVersion: number
  /** Only `REGISTERED` + `CREDIT` is a payable. */
  kind: 'CREDIT' | 'CASH' | 'DRAFT'
  openingBalance?: boolean
}

type CompanyStore = {
  rows: StoredPayable[]
  nextPayment: number
  /** Key → response of the first payment with it. */
  idempotency: Map<string, CreateSupplierPaymentResponse>
}

const store = new Map<number, CompanyStore>()

// === Sample data ===

export const PAYABLES_SEED = 15

type SeedRow = {
  supplier: number
  type: PurchaseType
  concept: string
  lines: number
  due: number
  total: string
  invoice?: string
  paid?: readonly { share: 'half' | 'third' | 'all'; at: number; method: PaymentMethod }[]
  kind?: 'CASH' | 'DRAFT'
}

/**
 * Suppliers of the supplier mock: 0 OfiCentro Dominicana, 1 Servicios Técnicos del Este, 2 Comercial La Duarte, 3
 * Distribuidora del Cibao 1 and 4 Suministros del Cibao 2. `due` is the due date in days relative to today; each
 * document is from 30 days before. `paid` are the payments already recorded (fraction of the total, days relative to
 * today).
 */
const SEED: readonly SeedRow[] = [
  { supplier: 0, type: 'PURCHASE', concept: 'Resma de papel bond 8½ × 11', lines: 3, due: 20, total: '21450.00', invoice: 'F-10234' },
  { supplier: 1, type: 'EXPENSE', concept: 'Mantenimiento de aires acondicionados', lines: 0, due: 5, total: '8260.00', invoice: 'ST-0091' },
  { supplier: 2, type: 'PURCHASE', concept: 'Cloro concentrado 1 gal', lines: 2, due: 0, total: '12200.00', paid: [{ share: 'third', at: -10, method: 'TRANSFER' }] },
  { supplier: 0, type: 'ASSET', concept: 'Laptop Latitude 5440', lines: 1, due: -10, total: '68500.00', invoice: 'F-10198' },
  { supplier: 3, type: 'PURCHASE', concept: 'Guantes de nitrilo (caja)', lines: 4, due: -25, total: '15340.00', paid: [{ share: 'half', at: -20, method: 'CHECK' }] },
  { supplier: 1, type: 'EXPENSE', concept: 'Servicio de fumigación', lines: 0, due: -40, total: '5900.00' },
  { supplier: 4, type: 'PURCHASE', concept: 'Detergente industrial', lines: 1, due: -55, total: '9440.00', invoice: 'SC-552' },
  { supplier: 2, type: 'ASSET', concept: 'Escritorio ejecutivo', lines: 2, due: -70, total: '27140.00', paid: [{ share: 'third', at: -80, method: 'CASH' }] },
  { supplier: 3, type: 'EXPENSE', concept: 'Transporte de mercancía', lines: 0, due: -85, total: '3540.00' },
  { supplier: 0, type: 'PURCHASE', concept: 'Tóner para impresora', lines: 2, due: -100, total: '11210.00', invoice: 'F-09987' },
  { supplier: 4, type: 'ASSET', concept: 'Hidrolavadora industrial', lines: 1, due: -130, total: '42480.00' },
  { supplier: 1, type: 'EXPENSE', concept: 'Reparación de planta eléctrica', lines: 0, due: 12, total: '17700.00' },
  { supplier: 2, type: 'PURCHASE', concept: 'Bolsas de basura 55 gal', lines: 1, due: -3, total: '4012.00' },
  { supplier: 0, type: 'PURCHASE', concept: 'Carpetas y archivadores', lines: 2, due: -15, total: '6490.00', paid: [{ share: 'all', at: -20, method: 'TRANSFER' }] },
  { supplier: 3, type: 'EXPENSE', concept: 'Publicidad en redes', lines: 0, due: 10, total: '2360.00', paid: [{ share: 'half', at: -15, method: 'CARD' }, { share: 'half', at: -5, method: 'CASH' }] },
  // They are not payables: the list does not show them and their detail answers 404.
  { supplier: 0, type: 'PURCHASE', concept: 'Compra de contado', lines: 1, due: 0, total: '1180.00', kind: 'CASH' },
  { supplier: 1, type: 'EXPENSE', concept: 'Borrador de gasto', lines: 0, due: 0, total: '590.00', kind: 'DRAFT' },
]

const padNumber = (count: number, width: number) => String(count).padStart(width, '0')
const supplierIdOf = (companyId: number, index: number) => `00000000-0000-4000-8000-${padNumber(companyId, 4)}${padNumber(index, 8)}`
/** Ids of the mock's payables (for the tests). */
export const payableIdOf = (companyId: number, index: number) => `00000000-0000-4000-c000-${padNumber(companyId, 4)}${padNumber(index, 8)}`
const voucherNumber = (count: number) => `PAG-${padNumber(count, 6)}`
/** The exact half or third in cents (the last payment of a paid one completes the total). */
const shareOf = (total: string, share: 'half' | 'third') => fromCents(toCents(total) / (share === 'half' ? 2n : 3n))

function seedStore(companyId: number, today: string): CompanyStore {
  const current: CompanyStore = { rows: [], nextPayment: 1, idempotency: new Map() }
  SEED.forEach((row, index) => {
    const dueDate = addDays(today, row.due)
    const supplierId = supplierIdOf(companyId, row.supplier)
    const stored: StoredPayable = {
      purchaseId: payableIdOf(companyId, index),
      purchaseNumber: `CMP-9${padNumber(index + 1, 5)}`, type: row.type, concept: row.concept, lineCount: row.lines,
      supplierId, supplierName: findMockSupplier(companyId, supplierId)?.name ?? 'Proveedor',
      supplierInvoiceNumber: row.invoice ?? null,
      ncf: row.type === 'EXPENSE' && index % 2 === 1 ? null : `B01${padNumber(80_000 + index + 1, 8)}`,
      documentDate: addDays(dueDate, -30), dueDate, total: row.total, payments: [], purchaseVersion: 1,
      kind: row.kind ?? 'CREDIT',
    }
    for (const part of row.paid ?? []) {
      const balance = balanceOf(stored)
      const amount = part.share === 'all' ? balance : shareOf(row.total, part.share)
      const paymentDate = addDays(today, part.at)
      stored.payments.push({
        id: `00000000-0000-4000-b000-${padNumber(companyId, 4)}${padNumber(current.nextPayment, 8)}`, number: voucherNumber(current.nextPayment),
        amount: toCents(amount) > toCents(balance) ? balance : amount, paymentDate, method: part.method,
        reference: part.method === 'TRANSFER' || part.method === 'CHECK' ? `REF-${padNumber(current.nextPayment, 4)}` : null,
        notes: null, createdBy: MOCK_USER, createdAt: `${paymentDate}T14:00:00.000Z`,
        isrWithheld: '0.00', itbisWithheld: '0.00', net: toCents(amount) > toCents(balance) ? balance : amount, withholding: null,
      })
      stored.purchaseVersion += 1
      current.nextPayment += 1
    }
    current.rows.push(stored)
  })
  return current
}

function companyStore(companyId: number, today: string): CompanyStore {
  let current = store.get(companyId)
  if (!current) {
    current = seedStore(companyId, today)
    store.set(companyId, current)
  }
  return current
}

/** Empties the memory (between tests). */
export function resetPayablesMock(): void {
  store.clear()
}

// === Derived responses ===

const paidOf = (payable: StoredPayable) => addMoney(...payable.payments.map((payment) => payment.amount))
const balanceOf = (payable: StoredPayable) => subtractMoney(payable.total, paidOf(payable))

function statusOf(payable: StoredPayable): PaymentStatus {
  const balance = balanceOf(payable)
  if (!hasBalance(balance)) return 'PAID'
  return balance === payable.total ? 'PENDING' : 'PARTIAL'
}

function toSummary(payable: StoredPayable, today: string): PayableSummary {
  const balance = balanceOf(payable)
  return {
    purchaseId: payable.purchaseId, purchaseNumber: payable.purchaseNumber, type: payable.type, concept: payable.concept, lineCount: payable.lineCount,
    supplierId: payable.supplierId, supplierName: payable.supplierName, supplierInvoiceNumber: payable.supplierInvoiceNumber, ncf: payable.ncf,
    documentDate: payable.documentDate, dueDate: payable.dueDate, total: payable.total, credited: '0.00', debited: '0.00', paid: paidOf(payable), balance, paymentStatus: statusOf(payable),
    daysOverdue: daysOverdue(payable.dueDate, balance, today), openingBalance: payable.openingBalance ?? false,
  }
}

const withheldOf = (payable: StoredPayable) => ({
  isrWithheld: addMoney(...payable.payments.map((payment) => payment.isrWithheld)), itbisWithheld: addMoney(...payable.payments.map((payment) => payment.itbisWithheld)),
})

/** The sample amounts carry 18 % ITBIS; only the expenses are services. */
function withholdableOf(companyId: number, payable: StoredPayable): Withholdable {
  const net = fromCents((toCents(payable.total) * 100n) / 118n)
  const sumUsed = (tax: 'isr' | 'itbis') => addMoney(...payable.payments.map((payment) => payment.withholding?.[tax]?.base ?? '0.00'))
  return {
    isrBase: subtractMoney(payable.type === 'EXPENSE' ? net : '0.00', sumUsed('isr')), itbisBase: subtractMoney(subtractMoney(payable.total, net), sumUsed('itbis')),
    isrConcept: (payable.payments.find((payment) => payment.withholding?.isr)?.withholding?.isr?.concept ?? null) as Withholdable['isrConcept'],
    supplierTaxId: findMockSupplier(companyId, payable.supplierId)?.taxId ?? null,
  }
}

const toDetail = (companyId: number, payable: StoredPayable, today: string): PayableDetail => ({
  ...toSummary(payable, today), purchaseVersion: payable.purchaseVersion, payments: [...payable.payments], ...withheldOf(payable), withholdable: withholdableOf(companyId, payable),
})

function totalsOf(rows: readonly PayableSummary[], payments: readonly SupplierPayment[], todayDate: string): PayablesTotals {
  const sumAmounts = (filter: (payableSummary: PayableSummary) => boolean) => addMoney(...rows.filter(filter).map((row) => row.balance))
  const buckets = Object.fromEntries(AGING_BUCKETS.map((right) => [AGING_SUMMARY_FIELD[right], sumAmounts((payable) => agingOf(payable.dueDate, payable.balance, todayDate) === right)]))
  return {
    outstanding: sumAmounts(() => true), overdue: sumAmounts((payable) => payable.daysOverdue > 0), ...buckets,
    paidInRange: addMoney(...payments.map((payment) => payment.amount)),
  } as PayablesTotals
}

const matchesSearch = (payableSummary: PayableSummary, search: string) =>
  [payableSummary.purchaseNumber, payableSummary.supplierInvoiceNumber, payableSummary.ncf, payableSummary.supplierName, payableSummary.concept].some((value) => value != null && normalizeText(value).includes(normalizeText(search)))

const invalidResponse = (errors: readonly string[]) => respondWith(400, false, 'Error de validación', errors.join('; '))

// === Validation of the payment ===

/** Errors `field: message` of the payment's body, or the normalized request. The balance is compared separately. */
function validatePayment(raw: unknown, payable: StoredPayable, todayDate: string, { isrBase, itbisBase }: Withholdable): { errors: string[] } | { request: CreateSupplierPaymentRequest } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { errors: ['body: Debe ser un objeto JSON'] }
  const body = raw as Record<string, unknown>
  const errors = new Map<string, string>()
  const addProblem = (field: string, message: string) => { if (!errors.has(field)) errors.set(field, message) }
  const textOf = (value: unknown) => (typeof value === 'string' ? value : '')
  for (const key of Object.keys(body)) if (!PAYMENT_FIELDS.includes(key)) addProblem(key, 'campo no permitido')
  for (const key of ['amount', 'paymentDate', 'method', 'account', 'reference', 'notes']) {
    if (body[key] !== undefined && body[key] !== null && typeof body[key] !== 'string') addProblem(key, 'Debe ser texto')
  }
  if (!PAYMENT_METHODS.includes(body.method as PaymentMethod)) addProblem('method', `Valor no permitido. Valores: ${PAYMENT_METHODS.join(', ')}`)
  if (textOf(body.account) !== '' && !UUID.test(textOf(body.account))) addProblem('account', 'Debe ser un UUID')
  const version = body.purchaseVersion
  if (typeof version !== 'number' || !Number.isInteger(version) || version < 0) addProblem('purchaseVersion', 'Es obligatorio y debe ser un entero')
  // The balance is validated after the 409: with the purchase already paid, the reason is the conflict, not the amount.
  const parsed = supplierPaymentSchema({ balance: '9999999999999.99', documentDate: payable.documentDate, today: todayDate, available: { isr: isrBase, itbis: itbisBase } }).safeParse({
    amount: textOf(body.amount), paymentDate: textOf(body.paymentDate), method: body.method,
    account: textOf(body.account), reference: textOf(body.reference), notes: textOf(body.notes),
    isrWithheld: '0.00', itbisWithheld: '0.00', ...withholdingValuesOf(body.withholding),
  })
  for (const issue of parsed.error?.issues ?? []) addProblem(issue.path.join('.') || 'body', issue.message)
  if (errors.size > 0 || !parsed.success) return { errors: [...errors].map(([field, message]) => `${field}: ${message}`) }
  return { request: toSupplierPaymentRequest(parsed.data, version as number) }
}

type PayableHandlerOptions = { latencyMs?: number; now?: () => Date; user?: string }

export function createPayablesHandlers({ latencyMs = MOCK_LATENCY_MS, now = () => new Date(), user = MOCK_USER }: PayableHandlerOptions = {}) {
  const base = `${apiBaseUrl}/companies/:companyId`
  const payablesOf = (current: CompanyStore) => current.rows.filter((row) => row.kind === 'CREDIT')
  const rowsOf = (companyId: number) => companyStore(companyId, todayIso(now())).rows
  return [
    withholdingRatesHandler(),
    ...openingBalanceHandlers<OpeningPayable>('payables', latencyMs, {
      partyOf: (row) => ({ taxId: row.supplierTaxId, name: row.supplierName, taxIdField: 'supplierTaxId', nameField: 'supplierName' }),
      parties: mockSuppliers,
      exists: (companyId, supplierId, number) => rowsOf(companyId)
        .some((payable) => payable.openingBalance && payable.supplierId === supplierId && payable.purchaseNumber.toLowerCase() === number.toLowerCase()),
      add: (companyId, { id, name }, row) => rowsOf(companyId).push({
        purchaseId: crypto.randomUUID(), purchaseNumber: row.number, type: row.type, concept: OPENING_BALANCE, lineCount: 0, supplierId: id,
        supplierName: name, supplierInvoiceNumber: null, ncf: null, documentDate: row.documentDate, dueDate: row.dueDate ?? row.documentDate,
        total: row.balance, payments: [], purchaseVersion: 0, kind: 'CREDIT', openingBalance: true,
      }),
      remove: (companyId, id) => removeOpening(rowsOf(companyId), (payable) => payable.purchaseId === id),
    }),
    http.get(`${base}/payables`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const todayDate = todayIso(now())
      const url = new URL(request.url)
      const errors: string[] = []
      const search = (url.searchParams.get('search') ?? '').trim()
      if (search.length > 100) errors.push('search: No debe superar 100 caracteres')
      const status = enumParam(url, 'status', STATUS_FILTERS, errors)
      const aging = enumParam(url, 'aging', AGING_BUCKETS, errors)
      const type = enumParam(url, 'type', PURCHASE_TYPES, errors)
      const sort = enumParam(url, 'sort', SORTS, errors) ?? 'dueDate'
      const includePaid = enumParam(url, 'includePaid', ['true', 'false'] as const, errors) === 'true'
      const supplierId = url.searchParams.get('supplierId') ?? undefined
      if (supplierId !== undefined && !UUID.test(supplierId)) errors.push('supplierId: Debe ser un UUID')
      const from = dateParam(url, 'from', errors)
      const to = dateParam(url, 'to', errors)
      if (from && to && from > to) errors.push('from: Debe ser anterior o igual a to')
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalidResponse(errors)

      const current = companyStore(companyId, todayDate)
      // Search, type and supplier also narrow "Pagado en el período"; status, aging and due date, only the rows.
      const scope = payablesOf(current).filter((payable) => (!supplierId || payable.supplierId === supplierId) && (!type || payable.type === type)
        && (!search || matchesSearch(toSummary(payable, todayDate), search)))
      const matching = scope.map((payable) => toSummary(payable, todayDate)).filter((payable) => {
        const open = hasBalance(payable.balance)
        if (status === 'OVERDUE') { if (!isOverdue(payable.dueDate, payable.balance, todayDate)) return false }
        else if (status) { if (payable.paymentStatus !== status) return false }
        else if (!includePaid && !open) return false
        if (aging && agingOf(payable.dueDate, payable.balance, todayDate) !== aging) return false
        return (!from || payable.dueDate >= from) && (!to || payable.dueDate <= to)
      })
      const compare = {
        dueDate: (left: PayableSummary, right: PayableSummary) => left.dueDate.localeCompare(right.dueDate),
        '-dueDate': (left: PayableSummary, right: PayableSummary) => right.dueDate.localeCompare(left.dueDate),
        '-balance': (left: PayableSummary, right: PayableSummary) => Number(toCents(right.balance) - toCents(left.balance)),
      }[sort]
      matching.sort((left, right) => compare(left, right) || left.purchaseNumber.localeCompare(right.purchaseNumber))
      const payments = scope.flatMap((payable) => payable.payments).filter((payment) => (!from || payment.paymentDate >= from) && (!to || payment.paymentDate <= to))
      return respondWith(200, true, 'Cuentas por pagar obtenidas', {
        items: matching.slice(page * size, (page + 1) * size),
        page, size, totalElements: matching.length, totalPages: Math.ceil(matching.length / size),
        summary: totalsOf(matching, payments, todayDate),
      })
    }),
    http.get(`${base}/payables/by-supplier`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const todayDate = todayIso(now())
      const url = new URL(request.url)
      const errors: string[] = []
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalidResponse(errors)
      const open = payablesOf(companyStore(companyId, todayDate)).map((payable) => toSummary(payable, todayDate)).filter((payable) => hasBalance(payable.balance))
      const toAmounts = (rows: typeof open) => {
        const { outstanding, overdue, current, d1_30, d31_60, d61_90, d90Plus } = totalsOf(rows, [], todayDate)
        return { outstanding, overdue, current, d1_30, d31_60, d61_90, d90Plus }
      }
      const all = [...new Set(open.map((payable) => payable.supplierId))].map((id) => {
        const own = open.filter((payable) => payable.supplierId === id)
        return { supplierId: id, supplierName: own[0].supplierName, ...toAmounts(own) }
      }).sort((left, right) => Number(toCents(right.outstanding) - toCents(left.outstanding)) || left.supplierId.localeCompare(right.supplierId))
      return respondWith(200, true, 'Antigüedad de saldos obtenida', {
        items: all.slice(page * size, (page + 1) * size),
        page, size, totalElements: all.length, totalPages: Math.ceil(all.length / size), summary: toAmounts(open), asOf: todayDate,
      })
    }),
    http.get(`${base}/payables/:purchaseId`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const todayDate = todayIso(now())
      const found = payablesOf(companyStore(companyId, todayDate)).find((payable) => payable.purchaseId === params.purchaseId)
      return found ? respondWith(200, true, 'Cuenta por pagar obtenida', toDetail(companyId, found, todayDate)) : respondWith(404, false, NOT_FOUND, null)
    }),
    http.post(`${base}/purchases/:purchaseId/payments`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key || !UUID.test(key)) return invalidResponse(['Idempotency-Key: Es obligatorio y debe ser un UUID'])
      const body: unknown = await request.json().catch(() => null)
      // From here on there is no `await`: two requests with the same key cannot interleave.
      const todayDate = todayIso(now())
      const current = companyStore(companyId, todayDate)
      // The same key returns the first result, without recording another payment.
      const repeated = current.idempotency.get(key)
      if (repeated) return respondWith(201, true, 'Pago registrado correctamente', repeated)
      const found = payablesOf(current).find((payable) => payable.purchaseId === params.purchaseId)
      if (!found) return respondWith(404, false, NOT_FOUND, null)
      const result = validatePayment(body, found, todayDate, withholdableOf(companyId, found))
      if ('errors' in result) return invalidResponse(result.errors)
      const balance = balanceOf(found)
      if (!hasBalance(balance) || result.request.purchaseVersion !== found.purchaseVersion) return maskedConflict()
      if (toCents(result.request.amount) > toCents(balance)) return invalidResponse([`amount: ${AMOUNT_OVER_BALANCE}`])
      const { withholding, errors } = mockWithhold(result.request.withholding, {
        taxId: findMockSupplier(companyId, found.supplierId)?.taxId ?? null, ncf: found.ncf, date: result.request.paymentDate,
      })
      if (errors.length > 0) return invalidResponse(errors)
      const isrWithheld = withholding.isr?.amount ?? '0.00'
      const itbisWithheld = withholding.itbis?.amount ?? '0.00'
      const count = current.nextPayment
      const payment: SupplierPayment = {
        id: crypto.randomUUID(), number: voucherNumber(count), amount: result.request.amount, paymentDate: result.request.paymentDate,
        method: result.request.method ?? null, reference: result.request.reference ?? null, notes: result.request.notes ?? null,
        createdBy: user, createdAt: now().toISOString(), isrWithheld, itbisWithheld,
        net: subtractMoney(subtractMoney(result.request.amount, isrWithheld), itbisWithheld),
        withholding: result.request.withholding ? withholding : null,
      }
      current.nextPayment += 1
      found.payments.push(payment)
      found.purchaseVersion += 1
      const response: CreateSupplierPaymentResponse = {
        payment, balance: balanceOf(found), paymentStatus: statusOf(found), purchaseVersion: found.purchaseVersion,
        ...withheldOf(found), withholdable: withholdableOf(companyId, found),
      }
      current.idempotency.set(key, response)
      return respondWith(201, true, 'Pago registrado correctamente', response)
    }),
  ]
}
