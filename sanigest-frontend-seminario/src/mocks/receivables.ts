import { delay, http } from 'msw'
import { agingOf, AGING_SUMMARY_FIELD, daysOverdue, hasBalance, isOverdue } from '@/services/receivables/aging'
import { paymentSchema, toPaymentRequest, AMOUNT_OVER_BALANCE } from '@/schemas/receivables'
import { isOnlyWithheld } from '@/schemas/sharedLedger'
import {
  AGING_BUCKETS, PAYMENT_METHODS, REMINDER_DAYS, SORTS, STATUS_FILTERS, type CreatePaymentRequest, type CreatePaymentResponse, type Payment, type PaymentMethod,
  type OpeningReceivable, type PaymentStatus, type ReceivableDetail, type ReceivableSummary, type ReceivablesTotals,
  type ReminderDay,
} from '@/types/receivables'
import { withholdingDefaults, type WithholdingBases } from '@/services/shared-ledger/withholding'
import { apiBaseUrl } from '@/shared/config/env'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { addMoney, fromCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import { findMockCustomer, mockCustomers } from './customers'
import { openingBalanceHandlers, removeOpening } from './openingBalances'
import { companyOf, dateParam, enumParam, normalizeText, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respondWith } from './mockSupport'

/**
 * Simulated accounts receivable and collections backend: for the tests (MSW in Node) and, with VITE_MOCK_RECEIVABLES, in the
 * browser.
 *
 * It is **standalone**: billing-service's real invoices cannot be modified from here, so it uses its own invoices
 * (`FAC-9xxxxx`, which do not exist in `/invoices`) and the customers of the customer mock. The collections
 * recalculate the balance and the status in memory, with the contract's validations: amount > balance, reference
 * according to the method, dates, masked 409 (invoice already paid or old `invoiceVersion`) and idempotency by
 * `Idempotency-Key`.
 *
 * "Today" comes from `now` (injectable): the sample data is dated relative to it and `daysOverdue`, the aging and
 * `OVERDUE` are calculated with it, so that the tests are deterministic.
 */

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const PAYMENT_FIELDS = ['amount', 'paymentDate', 'method', 'account', 'reference', 'notes', 'invoiceVersion', 'isrWithheld', 'itbisWithheld']
export const MOCK_USER = 'Usuario de prueba'

type StoredReceivable = {
  invoiceId: string
  invoiceNumber: string
  ncf: string
  customerId: string
  customerName: string
  issueDate: string
  dueDate: string
  total: string
  payments: Payment[]
  invoiceVersion: number
  openingBalance?: boolean
  lastReminderOn?: string
}

type CompanyStore = {
  rows: StoredReceivable[]
  nextPayment: number
  reminderDays: ReminderDay[]
  /** Key → response of the first collection with it. */
  idempotency: Map<string, CreatePaymentResponse>
}

const store = new Map<number, CompanyStore>()

// === Sample data ===

export const RECEIVABLES_SEED = 15

/**
 * Customers of the customer mock: 0 Sarai Rodríguez, 1 Joan Manuel Vásquez, 2 Ángel Manuel Francis Santana, 3 Ana
 * Pérez 1, 4 Farmacia 2 and 5 Carmen Báez 3. `due` is the due date in days relative to today; each invoice is
 * issued 30 days before. `paid` are the collections already recorded (fraction of the total, days relative to
 * today).
 */
const SEED: readonly { customer: number; due: number; total: string; paid?: readonly { share: 'half' | 'third' | 'all'; at: number; method: PaymentMethod }[] }[] = [
  { customer: 0, due: 20, total: '18500.00' },
  { customer: 1, due: 5, total: '4130.00' },
  { customer: 3, due: 0, total: '11505.00', paid: [{ share: 'third', at: -10, method: 'TRANSFER' }] },
  { customer: 0, due: -10, total: '3835.00' },
  { customer: 4, due: -25, total: '49560.00', paid: [{ share: 'half', at: -20, method: 'CHECK' }] },
  { customer: 1, due: -40, total: '37760.00' },
  { customer: 5, due: -55, total: '5900.00' },
  { customer: 0, due: -70, total: '21830.00', paid: [{ share: 'third', at: -80, method: 'CASH' }] },
  { customer: 2, due: -85, total: '1475.00' },
  { customer: 1, due: -100, total: '9440.00' },
  { customer: 4, due: -130, total: '16240.00' },
  { customer: 5, due: 12, total: '2950.00' },
  { customer: 3, due: -3, total: '7316.50' },
  { customer: 0, due: -15, total: '12980.00', paid: [{ share: 'all', at: -20, method: 'TRANSFER' }] },
  { customer: 1, due: 10, total: '826.00', paid: [{ share: 'half', at: -15, method: 'CARD' }, { share: 'half', at: -5, method: 'CASH' }] },
]

const padNumber = (count: number, width: number) => String(count).padStart(width, '0')
const customerIdOf = (companyId: number, index: number) => `00000000-0000-4000-9000-${padNumber(companyId, 4)}${padNumber(index, 8)}`
const receiptNumber = (count: number) => `REC-${padNumber(count, 6)}`
/** The exact half or third in cents (the last collection of a paid one completes the total). */
const shareOf = (total: string, share: 'half' | 'third') => fromCents(toCents(total) / (share === 'half' ? 2n : 3n))

function seedStore(companyId: number, today: string): CompanyStore {
  const current: CompanyStore = { rows: [], nextPayment: 1, reminderDays: [], idempotency: new Map() }
  SEED.forEach((row, index) => {
    const dueDate = addDays(today, row.due)
    const issueDate = addDays(dueDate, -30)
    const stored: StoredReceivable = {
      invoiceId: `00000000-0000-4000-d000-${padNumber(companyId, 4)}${padNumber(index, 8)}`,
      invoiceNumber: `FAC-9${padNumber(index + 1, 5)}`, ncf: `B01${padNumber(90_000 + index + 1, 8)}`,
      customerId: customerIdOf(companyId, row.customer),
      customerName: findMockCustomer(companyId, customerIdOf(companyId, row.customer))?.fullName ?? 'Cliente',
      issueDate, dueDate, total: row.total, payments: [], invoiceVersion: 1,
    }
    for (const part of row.paid ?? []) {
      const balance = balanceOf(stored)
      const amount = part.share === 'all' ? balance : shareOf(row.total, part.share)
      const paymentDate = addDays(today, part.at)
      stored.payments.push({
        id: `00000000-0000-4000-e000-${padNumber(companyId, 4)}${padNumber(current.nextPayment, 8)}`, number: receiptNumber(current.nextPayment),
        amount: toCents(amount) > toCents(balance) ? balance : amount, paymentDate, method: part.method,
        reference: part.method === 'TRANSFER' || part.method === 'CHECK' ? `REF-${padNumber(current.nextPayment, 4)}` : null,
        notes: null, createdBy: MOCK_USER, createdAt: `${paymentDate}T14:00:00.000Z`,
        isrWithheld: '0.00', itbisWithheld: '0.00', net: toCents(amount) > toCents(balance) ? balance : amount, withholding: null,
      })
      stored.invoiceVersion += 1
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
export function resetReceivablesMock(): void {
  store.clear()
}

// === Derived responses ===

const collectedOf = (stored: StoredReceivable) => addMoney(...stored.payments.map((payment) => payment.amount))
const balanceOf = (stored: StoredReceivable) => subtractMoney(stored.total, collectedOf(stored))

function statusOf(stored: StoredReceivable): PaymentStatus {
  const balance = balanceOf(stored)
  if (!hasBalance(balance)) return 'PAID'
  return balance === stored.total ? 'PENDING' : 'PARTIAL'
}

function toSummary(stored: StoredReceivable, today: string): ReceivableSummary {
  const balance = balanceOf(stored)
  return {
    invoiceId: stored.invoiceId, invoiceNumber: stored.invoiceNumber, ncf: stored.ncf, customerId: stored.customerId, customerName: stored.customerName,
    issueDate: stored.issueDate, dueDate: stored.dueDate, total: stored.total, credited: '0.00', collected: collectedOf(stored), balance, paymentStatus: statusOf(stored),
    daysOverdue: daysOverdue(stored.dueDate, balance, today), openingBalance: stored.openingBalance ?? false,
  }
}

const withheldOf = (stored: StoredReceivable) => ({
  isrWithheld: addMoney(...stored.payments.map((payment) => payment.isrWithheld)), itbisWithheld: addMoney(...stored.payments.map((payment) => payment.itbisWithheld)),
})
/** The sample amounts carry 18 % ITBIS. */
function withholdableOf(stored: StoredReceivable): WithholdingBases {
  const net = fromCents((toCents(stored.total) * 100n) / 118n)
  const { isrWithheld, itbisWithheld } = withheldOf(stored)
  return { isr: subtractMoney(net, isrWithheld), itbis: subtractMoney(subtractMoney(stored.total, net), itbisWithheld) }
}

function toDetail(stored: StoredReceivable, today: string): ReceivableDetail {
  const { isr, itbis } = withholdableOf(stored)
  return {
    ...toSummary(stored, today), invoiceVersion: stored.invoiceVersion, payments: [...stored.payments], ...withheldOf(stored), isrWithholdable: isr, itbisWithholdable: itbis,
    lastReminderOn: stored.lastReminderOn ?? null,
  }
}

function totalsOf(rows: readonly ReceivableSummary[], payments: readonly Payment[], todayDate: string): ReceivablesTotals {
  const sumAmounts = (filter: (receivableSummary: ReceivableSummary) => boolean) => addMoney(...rows.filter(filter).map((row) => row.balance))
  const buckets = Object.fromEntries(AGING_BUCKETS.map((right) => [AGING_SUMMARY_FIELD[right], sumAmounts((receivable) => agingOf(receivable.dueDate, receivable.balance, todayDate) === right)]))
  return {
    outstanding: sumAmounts(() => true), overdue: sumAmounts((receivable) => receivable.daysOverdue > 0), ...buckets,
    collectedInRange: addMoney(...payments.map((payment) => payment.amount)),
  } as ReceivablesTotals
}

const matchesSearch = (receivableSummary: ReceivableSummary, search: string) =>
  [receivableSummary.invoiceNumber, receivableSummary.ncf, receivableSummary.customerName].some((value) => normalizeText(value).includes(normalizeText(search)))

const invalidResponse = (errors: readonly string[]) => respondWith(400, false, 'Error de validación', errors.join('; '))

// === Validation of the collection ===

/** Errors `field: message` of the collection's body, or the normalized request. The balance is compared separately. */
function validatePayment(raw: unknown, stored: StoredReceivable, todayDate: string): { errors: string[] } | { request: CreatePaymentRequest } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { errors: ['body: Debe ser un objeto JSON'] }
  const body = raw as Record<string, unknown>
  const errors = new Map<string, string>()
  const addProblem = (field: string, message: string) => { if (!errors.has(field)) errors.set(field, message) }
  const textOf = (value: unknown) => (typeof value === 'string' ? value : '')
  for (const key of Object.keys(body)) if (!PAYMENT_FIELDS.includes(key)) addProblem(key, 'campo no permitido')
  for (const key of ['amount', 'paymentDate', 'method', 'account', 'reference', 'notes', 'isrWithheld', 'itbisWithheld']) {
    if (body[key] !== undefined && body[key] !== null && typeof body[key] !== 'string') addProblem(key, 'Debe ser texto')
  }
  const withheld = { withholds: body.isrWithheld !== undefined || body.itbisWithheld !== undefined, isrWithheld: textOf(body.isrWithheld), itbisWithheld: textOf(body.itbisWithheld) }
  // The whole amount is withholding: it carries no method or account.
  const noMoney = isOnlyWithheld({ ...withheld, amount: textOf(body.amount) })
  if (noMoney) for (const key of ['method', 'account']) if (body[key] !== undefined) addProblem(key, 'No aplica: todo el monto es retención')
  if (!noMoney && !PAYMENT_METHODS.includes(body.method as PaymentMethod)) addProblem('method', `Valor no permitido. Valores: ${PAYMENT_METHODS.join(', ')}`)
  if (textOf(body.account) !== '' && !UUID.test(textOf(body.account))) addProblem('account', 'Debe ser un UUID')
  const version = body.invoiceVersion
  if (typeof version !== 'number' || !Number.isInteger(version) || version < 0) addProblem('invoiceVersion', 'Es obligatorio y debe ser un entero')
  // The balance is validated after the 409: with the invoice already paid, the reason is the conflict, not the amount.
  const parsed = paymentSchema({ balance: '9999999999999.99', issueDate: stored.issueDate, today: todayDate, withholdable: withholdableOf(stored) }).safeParse({
    amount: textOf(body.amount), paymentDate: textOf(body.paymentDate), method: noMoney ? 'CASH' : body.method,
    account: textOf(body.account), reference: textOf(body.reference), notes: textOf(body.notes),
    ...withholdingDefaults(), ...withheld,
  })
  for (const issue of parsed.error?.issues ?? []) addProblem(String(issue.path[0] ?? 'body'), issue.message)
  if (errors.size > 0 || !parsed.success) return { errors: [...errors].map(([field, message]) => `${field}: ${message}`) }
  return { request: toPaymentRequest(parsed.data, version as number) }
}

type ReceivableHandlerOptions = { latencyMs?: number; now?: () => Date; user?: string }

export function createReceivablesHandlers({ latencyMs = MOCK_LATENCY_MS, now = () => new Date(), user = MOCK_USER }: ReceivableHandlerOptions = {}) {
  const base = `${apiBaseUrl}/companies/:companyId`
  const rowsOf = (companyId: number) => companyStore(companyId, todayIso(now())).rows
  return [
    ...openingBalanceHandlers<OpeningReceivable>('receivables', latencyMs, {
      partyOf: (row) => ({ taxId: row.customerTaxId, name: row.customerName, taxIdField: 'customerTaxId', nameField: 'customerName' }),
      parties: mockCustomers,
      exists: (companyId, customerId, number) => rowsOf(companyId)
        .some((stored) => stored.openingBalance && stored.customerId === customerId && stored.invoiceNumber.toLowerCase() === number.toLowerCase()),
      add: (companyId, { id, name }, row) => rowsOf(companyId).push({
        invoiceId: crypto.randomUUID(), invoiceNumber: row.number, ncf: '', customerId: id, customerName: name, issueDate: row.issueDate,
        dueDate: row.dueDate ?? row.issueDate, total: row.balance, payments: [], invoiceVersion: 0, openingBalance: true,
      }),
      remove: (companyId, id) => removeOpening(rowsOf(companyId), (stored) => stored.invoiceId === id),
    }),
    http.get(`${base}/receivables`, async ({ params, request }) => {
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
      const sort = enumParam(url, 'sort', SORTS, errors) ?? 'dueDate'
      const includePaid = enumParam(url, 'includePaid', ['true', 'false'] as const, errors) === 'true'
      const customerId = url.searchParams.get('customerId') ?? undefined
      if (customerId !== undefined && !UUID.test(customerId)) errors.push('customerId: Debe ser un UUID')
      const from = dateParam(url, 'from', errors)
      const to = dateParam(url, 'to', errors)
      if (from && to && from > to) errors.push('from: Debe ser anterior o igual a to')
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalidResponse(errors)

      const current = companyStore(companyId, todayDate)
      // Search and customer also narrow "Cobrado en el período"; status, aging and due date, only the rows.
      const scope = current.rows.filter((row) => (!customerId || row.customerId === customerId) && (!search || matchesSearch(toSummary(row, todayDate), search)))
      const matching = scope.map((stored) => toSummary(stored, todayDate)).filter((receivable) => {
        const open = hasBalance(receivable.balance)
        if (status === 'OVERDUE') { if (!isOverdue(receivable.dueDate, receivable.balance, todayDate)) return false }
        else if (status) { if (receivable.paymentStatus !== status) return false }
        else if (!includePaid && !open) return false
        if (aging && agingOf(receivable.dueDate, receivable.balance, todayDate) !== aging) return false
        return (!from || receivable.dueDate >= from) && (!to || receivable.dueDate <= to)
      })
      const compare = {
        dueDate: (left: ReceivableSummary, right: ReceivableSummary) => left.dueDate.localeCompare(right.dueDate),
        '-dueDate': (left: ReceivableSummary, right: ReceivableSummary) => right.dueDate.localeCompare(left.dueDate),
        '-balance': (left: ReceivableSummary, right: ReceivableSummary) => Number(toCents(right.balance) - toCents(left.balance)),
      }[sort]
      matching.sort((left, right) => compare(left, right) || left.invoiceNumber.localeCompare(right.invoiceNumber))
      const payments = scope.flatMap((stored) => stored.payments).filter((payment) => (!from || payment.paymentDate >= from) && (!to || payment.paymentDate <= to))
      return respondWith(200, true, 'Cuentas por cobrar obtenidas', {
        items: matching.slice(page * size, (page + 1) * size),
        page, size, totalElements: matching.length, totalPages: Math.ceil(matching.length / size),
        summary: totalsOf(matching, payments, todayDate),
      })
    }),
    // Before `/:invoiceId`: "customer-balances" is not an id.
    http.get(`${base}/receivables/customer-balances`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const ids = (new URL(request.url).searchParams.get('customerIds') ?? '').split(',').filter(Boolean)
      if (ids.length === 0 || ids.length > 100) return invalidResponse(['customerIds: Debe tener entre 1 y 100 elementos'])
      if (!ids.every((id) => UUID.test(id))) return invalidResponse(['customerIds: Debe ser un UUID'])
      const { rows } = companyStore(companyId, todayIso(now()))
      return respondWith(200, true, 'Saldos obtenidos', [...new Set(ids)].map((customerId) => ({
        customerId, outstandingBalance: addMoney(...rows.filter((row) => row.customerId === customerId).map(balanceOf)),
      })))
    }),
    http.get(`${base}/receivables/by-customer`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const todayDate = todayIso(now())
      const url = new URL(request.url)
      const errors: string[] = []
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalidResponse(errors)
      const open = companyStore(companyId, todayDate).rows.map((row) => toSummary(row, todayDate)).filter((receivable) => hasBalance(receivable.balance))
      const toAmounts = (rows: typeof open) => {
        const { outstanding, overdue, current, d1_30, d31_60, d61_90, d90Plus } = totalsOf(rows, [], todayDate)
        return { outstanding, overdue, current, d1_30, d31_60, d61_90, d90Plus }
      }
      const all = [...new Set(open.map((receivable) => receivable.customerId))].map((id) => {
        const own = open.filter((receivable) => receivable.customerId === id)
        return { customerId: id, customerName: own[0].customerName, ...toAmounts(own) }
      }).sort((left, right) => Number(toCents(right.outstanding) - toCents(left.outstanding)) || left.customerId.localeCompare(right.customerId))
      return respondWith(200, true, 'Antigüedad de saldos obtenida', {
        items: all.slice(page * size, (page + 1) * size),
        page, size, totalElements: all.length, totalPages: Math.ceil(all.length / size), summary: toAmounts(open), asOf: todayDate,
      })
    }),
    // Before `/:invoiceId`: "payments" is not an id.
    http.get(`${base}/receivables/payments`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const errors: string[] = []
      const customerId = url.searchParams.get('customerId') ?? ''
      if (!UUID.test(customerId)) errors.push('customerId: Debe ser un UUID')
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalidResponse(errors)
      const all = rowsOf(companyId).filter((stored) => stored.customerId === customerId)
        .flatMap(({ invoiceId, invoiceNumber, payments }) => payments.map((payment) => ({ invoiceId, invoiceNumber, payment })))
        .sort((left, right) => right.payment.paymentDate.localeCompare(left.payment.paymentDate) || right.payment.createdAt.localeCompare(left.payment.createdAt))
      return respondWith(200, true, 'Cobros obtenidos', {
        items: all.slice(page * size, (page + 1) * size), page, size, totalElements: all.length, totalPages: Math.ceil(all.length / size),
      })
    }),
    // Before `/:invoiceId`: "reminder-schedule" is not an id.
    http.get(`${base}/receivables/reminder-schedule`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { reminderDays } = companyStore(companyId, todayIso(now()))
      return respondWith(200, true, 'Recordatorios automáticos obtenidos', { days: reminderDays, included: true })
    }),
    http.put(`${base}/receivables/reminder-schedule`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { days } = await request.json() as { days: ReminderDay[] }
      if (!Array.isArray(days) || !days.every((day) => REMINDER_DAYS.includes(day))) {
        return invalidResponse([`days: Valor no permitido. Valores: ${REMINDER_DAYS.join(', ')}`])
      }
      const current = companyStore(companyId, todayIso(now()))
      current.reminderDays = REMINDER_DAYS.filter((day) => days.includes(day))
      return respondWith(200, true, 'Recordatorios automáticos guardados', { days: current.reminderDays, included: true })
    }),
    http.get(`${base}/receivables/:invoiceId`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const todayDate = todayIso(now())
      const found = companyStore(companyId, todayDate).rows.find((row) => row.invoiceId === params.invoiceId)
      return found ? respondWith(200, true, 'Cuenta por cobrar obtenida', toDetail(found, todayDate)) : respondWith(404, false, NOT_FOUND, null)
    }),
    http.post(`${base}/receivables/:invoiceId/reminders`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { includeOverdue } = await request.json() as { includeOverdue?: boolean }
      const todayDate = todayIso(now())
      const { rows } = companyStore(companyId, todayDate)
      const found = rows.find((row) => row.invoiceId === params.invoiceId)
      if (!found) return respondWith(404, false, NOT_FOUND, null)
      const recipientEmail = findMockCustomer(companyId, found.customerId)?.email
      if (!recipientEmail) return invalidResponse(['customerId: El cliente no tiene correo. Agrégalo en su ficha'])
      if (!hasBalance(balanceOf(found))) return invalidResponse(['invoiceId: La cuenta ya no tiene saldo pendiente'])
      if (found.lastReminderOn === todayDate) return invalidResponse(['invoiceId: Ya se envió un recordatorio de esta cuenta hoy'])
      const documents = rows.filter((row) => row === found
        || (includeOverdue && row.customerId === found.customerId && isOverdue(row.dueDate, balanceOf(row), todayDate)))
      for (const stored of documents) stored.lastReminderOn = todayDate
      return respondWith(200, true, 'Recordatorio enviado', {
        recipientEmail, documents: documents.length, total: addMoney(...documents.map(balanceOf)), sentOn: todayDate,
      })
    }),
    http.post(`${base}/invoices/:invoiceId/payments`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key || !UUID.test(key)) return invalidResponse(['Idempotency-Key: Es obligatorio y debe ser un UUID'])
      const body: unknown = await request.json().catch(() => null)
      // From here on there is no `await`: two requests with the same key cannot interleave.
      const todayDate = todayIso(now())
      const current = companyStore(companyId, todayDate)
      // The same key returns the first result, without recording another collection.
      const repeated = current.idempotency.get(key)
      if (repeated) return respondWith(201, true, 'Cobro registrado correctamente', repeated)
      const found = current.rows.find((row) => row.invoiceId === params.invoiceId)
      if (!found) return respondWith(404, false, NOT_FOUND, null)
      const result = validatePayment(body, found, todayDate)
      if ('errors' in result) return invalidResponse(result.errors)
      const balance = balanceOf(found)
      if (!hasBalance(balance) || result.request.invoiceVersion !== found.invoiceVersion) return maskedConflict()
      if (toCents(result.request.amount) > toCents(balance)) return invalidResponse([`amount: ${AMOUNT_OVER_BALANCE}`])
      const { isrWithheld = '0.00', itbisWithheld = '0.00' } = result.request
      const count = current.nextPayment
      const payment: Payment = {
        id: crypto.randomUUID(), number: receiptNumber(count), amount: result.request.amount, paymentDate: result.request.paymentDate,
        method: result.request.method ?? null, reference: result.request.reference ?? null, notes: result.request.notes ?? null,
        createdBy: user, createdAt: now().toISOString(), isrWithheld, itbisWithheld,
        net: subtractMoney(subtractMoney(result.request.amount, isrWithheld), itbisWithheld), withholding: null,
      }
      current.nextPayment += 1
      found.payments.push(payment)
      found.invoiceVersion += 1
      const response: CreatePaymentResponse = {
        payment, balance: balanceOf(found), paymentStatus: statusOf(found), invoiceVersion: found.invoiceVersion, ...withheldOf(found),
      }
      current.idempotency.set(key, response)
      return respondWith(201, true, 'Cobro registrado correctamente', response)
    }),
  ]
}
