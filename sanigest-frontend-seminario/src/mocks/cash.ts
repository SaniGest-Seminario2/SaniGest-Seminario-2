import { delay, http } from 'msw'
import {
  appliedByTender, cashDifference, closingNotesRequired, collectionTotals, NOTES_MAX, NOTES_REQUIRED, toTenders, validateCollection,
} from '@/services/cash/cashMath'
import {
  SESSION_STATUSES, TENDER_METHODS, type CashSessionDetail, type Collection, type CreateCollectionResponse, type SessionTotals,
  type TenderMethod,
} from '@/types/cash'
import type { CashSession } from '@/types/cashSession'
import { extensionLimit, hoursRange, MAX_HOURS, plusHours } from '@/services/cash/sessionTime'
import type { ReceivableDetail } from '@/types/receivables'
import { apiBaseUrl } from '@/shared/config/env'
import { todayIso } from '@/shared/lib/businessDate'
import { addMoney, fromCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import { NORMALIZED_MONEY } from '@/shared/lib/money'
import { companyOf, dateParam, enumParam, maskedConflict, MOCK_LATENCY_MS, queryInt, respondWith } from './mockSupport'

/**
 * Simulated cash register and collections backend (the backend's docs/cash-api.md): for the tests (MSW in Node) and, with
 * VITE_MOCK_CASH, in the browser.
 *
 * It only simulates the shifts: it does **not** answer `/receivables`. The invoices are those of accounts receivable (the
 * real billing-service or its mock) and each collection is recorded like the backend does: one
 * `POST /invoices/{id}/payments` per payment method with an applied amount, with the change deducted from the **last**
 * cash one, forwarding the token. The shifts are per user (the request's token) and company; each user starts with a
 * previous closed shift with a negative difference, and the company with one of another cashier. Without `readAll`
 * (`CASH_SESSIONS_READ`), the list and the detail are limited to one's own shifts, `cashierId` is ignored and someone
 * else's shift answers 404. It applies all the contract's rules: one open shift per user, excess against the cash,
 * references, unknown properties (400), masked 409 and idempotency by `Idempotency-Key`. The time comes from `now`
 * (injectable).
 */

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
export const MOCK_CASHIER = 'Usuario de prueba'
/** The cashier of the other person's shift seeded in each company. */
export const OTHER_CASHIER = 'Luisa Gómez'
export const OTHER_CASHIER_ID = '00000000-0000-4000-e000-000000000001'
export const NO_OPEN_SESSION = 'No tienes un turno de caja abierto'
export const SESSION_NOT_FOUND = 'El turno de caja no existe en la empresa'

/** `expired` and the totals are derived when answering. */
type StoredSession = Omit<CashSession, 'totals' | 'expired'> & { collections: Collection[] }
type CompanyStore = {
  sessions: StoredSession[]
  /** Users already seeded (with their previous closed shift). */
  seeded: Set<string>
  /** Token → id of the user (UUID). */
  users: Map<string, string>
  nextSession: number
  nextCollection: number
  /** `method:key` → response of the first attempt with it. */
  idempotency: Map<string, { status: number; data: unknown }>
}

const store = new Map<number, CompanyStore>()
/** Collection keys in progress. */
const inflight = new Set<string>()
const padNumber = (count: number, width: number) => String(count).padStart(width, '0')

function companyStore(companyId: number): CompanyStore {
  let current = store.get(companyId)
  if (!current) {
    current = { sessions: [], seeded: new Set(), users: new Map(), nextSession: 1, nextCollection: 1, idempotency: new Map() }
    store.set(companyId, current)
  }
  return current
}

/** Another cashier's open shift (for the tests). `expiresAt: null` = opened before the duration was requested. */
export function addOtherOpenSession(companyId: number, openedAt: Date, expiresAt: Date | null): string {
  const current = companyStore(companyId)
  const id = crypto.randomUUID()
  current.sessions.push({
    id, number: `CAJ-${padNumber(900 + current.sessions.length, 6)}`, cashierId: OTHER_CASHIER_ID, openedBy: OTHER_CASHIER, openedAt: openedAt.toISOString(),
    expiresAt: expiresAt?.toISOString() ?? null, openingFloat: '1000.00', status: 'OPEN', version: 0, countedCash: null, difference: null,
    closedAt: null, closedBy: null, notes: null, collections: [],
  })
  return id
}

/** Empties the memory (between tests). */
export function resetCashMock(): void {
  store.clear()
}

// === Derived ===

function totalsOf(session: StoredSession): SessionTotals {
  const tenders = session.collections.flatMap((collection) => collection.tenders)
  const cash = addMoney(...tenders.filter((tender) => tender.method === 'CASH').map((tender) => tender.amount))
  const cashChange = addMoney(...session.collections.map((collection) => collection.change))
  const netCash = subtractMoney(cash, cashChange)
  return {
    collected: addMoney(...session.collections.map((collection) => collection.applied)), cash, cashChange, netCash,
    otherMethods: addMoney(...tenders.filter((tender) => tender.method !== 'CASH').map((tender) => tender.amount)),
    expectedCash: addMoney(session.openingFloat, netCash), count: session.collections.length, cashSales: '0.00', cashRefunds: '0.00',
  }
}

const isExpired = (session: StoredSession, now: Date) => session.status === 'OPEN' && session.expiresAt !== null && now.getTime() >= Date.parse(session.expiresAt)
const toSession = (session: StoredSession, now: Date): CashSession => {
  const { collections, ...summary } = session
  return { ...summary, expired: isExpired(session, now), totals: totalsOf({ ...summary, collections }) }
}
const toDetail = (session: StoredSession, now: Date): CashSessionDetail => ({ ...toSession(session, now), collections: [...session.collections].reverse(), sales: [], refunds: [] })

const sessionNumber = (count: number) => `CAJ-${padNumber(count, 6)}`

/** The user's previous closed shift: a cash collection and a shortage of RD$ 150.00. */
function seedUser(current: CompanyStore, userKey: string, user: string, now: Date) {
  if (current.seeded.has(userKey)) return
  const first = current.seeded.size === 0
  current.seeded.add(userKey)
  const openedAt = new Date(now.getTime() - 26 * 3_600_000).toISOString()
  const closedAt = new Date(now.getTime() - 17 * 3_600_000).toISOString()
  const count = current.nextSession++
  const collection: Collection = {
    id: crypto.randomUUID(), number: `RCJ-${padNumber(current.nextCollection++, 6)}`, invoiceId: '00000000-0000-4000-c000-000000000000',
    invoiceNumber: 'FAC-000001', customerName: 'Cliente de contado', received: '1500.00', applied: '1500.00', change: '0.00',
    tenders: [{ method: 'CASH', amount: '1500.00', reference: null, paymentId: null }], notes: null, createdAt: openedAt,
  }
  const session: StoredSession = {
    id: crypto.randomUUID(), number: sessionNumber(count), cashierId: userId(current, userKey), openedBy: user, openedAt, expiresAt: plusHours(Date.parse(openedAt), 10), openingFloat: '2000.00',
    status: 'CLOSED', version: 3, countedCash: '3350.00', difference: '-150.00', closedAt, closedBy: user,
    notes: 'Faltante por cambio mal entregado', collections: [collection],
  }
  current.sessions.push(session)
  if (first) seedOther(current, now)
}

/** Another cashier's closed shift, from two days ago, which balanced. */
function seedOther(current: CompanyStore, now: Date) {
  current.sessions.push({
    id: crypto.randomUUID(), number: sessionNumber(current.nextSession++), cashierId: OTHER_CASHIER_ID, openedBy: OTHER_CASHIER,
    openedAt: new Date(now.getTime() - 50 * 3_600_000).toISOString(), expiresAt: null, openingFloat: '1000.00', status: 'CLOSED', version: 1,
    countedCash: '1000.00', difference: '0.00', closedAt: new Date(now.getTime() - 42 * 3_600_000).toISOString(),
    closedBy: OTHER_CASHIER, notes: null, collections: [],
  })
}

function userId(current: CompanyStore, userKey: string): string {
  let id = current.users.get(userKey)
  if (!id) {
    id = crypto.randomUUID()
    current.users.set(userKey, id)
  }
  return id
}

const invalidResponse = (errors: readonly string[]) => respondWith(400, false, 'Error de validación', errors.join('; '))

function unknownFields(body: Record<string, unknown>, allowed: readonly string[]): string[] {
  return Object.keys(body).filter((key) => !allowed.includes(key)).map((key) => `${key}: campo no permitido`)
}

const asObject = (raw: unknown) => (raw !== null && typeof raw === 'object' && !Array.isArray(raw) ? raw as Record<string, unknown> : null)
const isHours = (value: unknown) => typeof value === 'number' && Number.isInteger(value) && value >= 1 && value <= MAX_HOURS
const isVersion = (value: unknown): value is number => typeof value === 'number' && Number.isInteger(value) && value >= 0

type CashHandlerOptions = {
  latencyMs?: number
  now?: () => Date
  user?: string
  /** The user has `CASH_SESSIONS_READ`: they see everyone's shifts. By default, yes. */
  readAll?: boolean | ((request: Request) => boolean)
}

export function createCashHandlers({ latencyMs = MOCK_LATENCY_MS, now = () => new Date(), user = MOCK_CASHIER, readAll = true }: CashHandlerOptions = {}) {
  const base = `${apiBaseUrl}/companies/:companyId`

  /** Company, user (by their token) and store; or the error response. */
  function resolveContext(request: Request, rawCompanyId: unknown) {
    const companyId = companyOf(request, rawCompanyId)
    if (typeof companyId !== 'number') return { error: companyId } as const
    const userKey = request.headers.get('Authorization') ?? ''
    const current = companyStore(companyId)
    seedUser(current, userKey, user, now())
    const all = typeof readAll === 'function' ? readAll(request) : readAll
    return { companyId, current, userKey, cashierId: userId(current, userKey), readAll: all } as const
  }

  /** Same method and key → the first response. */
  function findRemembered(current: CompanyStore, scope: string, key: string | null) {
    if (!key || !UUID.test(key)) return { error: invalidResponse(['Idempotency-Key: Es obligatorio y debe ser un UUID']) } as const
    const hit = current.idempotency.get(`${scope}:${key}`)
    return hit ? { replay: respondWith(hit.status, true, 'Operación repetida', hit.data) } as const : { id: `${scope}:${key}` } as const
  }

  function storeCreated(current: CompanyStore, id: string, status: number, message: string, data: unknown) {
    current.idempotency.set(id, { status, data })
    return respondWith(status, true, message, data)
  }

  return [
    // --- Shifts ---
    http.get(`${base}/cash-sessions/current`, async ({ params, request }) => {
      await delay(latencyMs)
      const requestContext = resolveContext(request, params.companyId)
      if ('error' in requestContext) return requestContext.error
      const open = requestContext.current.sessions.find((session) => session.cashierId === requestContext.cashierId && session.status === 'OPEN')
      return open ? respondWith(200, true, 'Turno de caja obtenido', toSession(open, now())) : respondWith(404, false, NO_OPEN_SESSION, null)
    }),
    http.get(`${base}/cash-sessions`, async ({ params, request }) => {
      await delay(latencyMs)
      const requestContext = resolveContext(request, params.companyId)
      if ('error' in requestContext) return requestContext.error
      const url = new URL(request.url)
      const errors: string[] = []
      const status = enumParam(url, 'status', SESSION_STATUSES, errors)
      const from = dateParam(url, 'from', errors)
      const to = dateParam(url, 'to', errors)
      if (from && to && from > to) errors.push('from: Debe ser anterior o igual a to')
      // Without CASH_SESSIONS_READ, only one's own, and `cashierId` is ignored.
      const cashierId = requestContext.readAll ? url.searchParams.get('cashierId') || undefined : requestContext.cashierId
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalidResponse(errors)
      const rows = requestContext.current.sessions
        .filter((session) => (!status || session.status === status) && (!cashierId || session.cashierId === cashierId))
        .filter((session) => { const day = todayIso(new Date(session.openedAt)); return (!from || day >= from) && (!to || day <= to) })
        .sort((left, right) => right.openedAt.localeCompare(left.openedAt) || right.number.localeCompare(left.number))
        .map((session) => toSession(session, now()))
      return respondWith(200, true, 'Turnos obtenidos', {
        items: rows.slice(page * size, (page + 1) * size), page, size, totalElements: rows.length, totalPages: Math.ceil(rows.length / size),
      })
    }),
    http.get(`${base}/cash-sessions/:sessionId`, async ({ params, request }) => {
      await delay(latencyMs)
      const requestContext = resolveContext(request, params.companyId)
      if ('error' in requestContext) return requestContext.error
      // Someone else's, without CASH_SESSIONS_READ, answers like one that does not exist.
      const found = requestContext.current.sessions.find((session) => session.id === params.sessionId && (requestContext.readAll || session.cashierId === requestContext.cashierId))
      return found ? respondWith(200, true, 'Turno de caja obtenido', toDetail(found, now())) : respondWith(404, false, SESSION_NOT_FOUND, null)
    }),
    http.post(`${base}/cash-sessions`, async ({ params, request }) => {
      await delay(latencyMs)
      const requestContext = resolveContext(request, params.companyId)
      if ('error' in requestContext) return requestContext.error
      const body = asObject(await request.json().catch(() => null))
      // From here on there is no `await`: two requests with the same key cannot interleave.
      const memo = findRemembered(requestContext.current, 'open', request.headers.get('Idempotency-Key'))
      if ('error' in memo) return memo.error
      if ('replay' in memo) return memo.replay
      if (!body) return invalidResponse(['body: Debe ser un objeto JSON'])
      const errors = unknownFields(body, ['openingFloat', 'durationHours'])
      const { openingFloat, durationHours } = body
      if (typeof openingFloat !== 'string' || !NORMALIZED_MONEY.test(openingFloat)) errors.push('openingFloat: Debe ser un monto ≥ 0 con 2 decimales')
      if (!isHours(durationHours)) errors.push(`durationHours: ${hoursRange(MAX_HOURS)}`)
      if (errors.length > 0) return invalidResponse(errors)
      const openedAt = now()
      if (requestContext.current.sessions.some((session) => session.cashierId === requestContext.cashierId && session.status === 'OPEN')) return maskedConflict()
      const session: StoredSession = {
        id: crypto.randomUUID(), number: sessionNumber(requestContext.current.nextSession++), cashierId: requestContext.cashierId, openedBy: user,
        openedAt: openedAt.toISOString(), expiresAt: plusHours(openedAt.getTime(), durationHours as number), openingFloat: openingFloat as string, status: 'OPEN', version: 0, countedCash: null,
        difference: null, closedAt: null, closedBy: null, notes: null, collections: [],
      }
      requestContext.current.sessions.push(session)
      return storeCreated(requestContext.current, memo.id, 201, 'Caja abierta', toSession(session, now()))
    }),
    // Without an Idempotency-Key: the version prevents adding the hours twice.
    http.post(`${base}/cash-sessions/:sessionId/extend`, async ({ params, request }) => {
      await delay(latencyMs)
      const requestContext = resolveContext(request, params.companyId)
      if ('error' in requestContext) return requestContext.error
      const body = asObject(await request.json().catch(() => null))
      const found = requestContext.current.sessions.find((session) => session.id === params.sessionId && session.cashierId === requestContext.cashierId)
      if (!found) return respondWith(404, false, SESSION_NOT_FOUND, null)
      if (!body) return invalidResponse(['body: Debe ser un objeto JSON'])
      const errors = unknownFields(body, ['hours', 'version'])
      if (!isHours(body.hours)) errors.push(`hours: ${hoursRange(MAX_HOURS)}`)
      if (!isVersion(body.version)) errors.push('version: Es obligatorio y debe ser un entero')
      if (errors.length > 0) return invalidResponse(errors)
      if (found.status !== 'OPEN' || found.expiresAt === null || isExpired(found, now()) || body.version !== found.version) return maskedConflict()
      if ((body.hours as number) > extensionLimit(found.expiresAt, now().getTime())) return invalidResponse(['hours: El turno no puede vencer a más de 12 horas de ahora'])
      found.expiresAt = plusHours(Date.parse(found.expiresAt), body.hours as number)
      found.version += 1
      return respondWith(200, true, 'Turno extendido correctamente', toSession(found, now()))
    }),
    http.post(`${base}/cash-sessions/:sessionId/close`, async ({ params, request }) => {
      await delay(latencyMs)
      const requestContext = resolveContext(request, params.companyId)
      if ('error' in requestContext) return requestContext.error
      const body = asObject(await request.json().catch(() => null))
      const memo = findRemembered(requestContext.current, 'close', request.headers.get('Idempotency-Key'))
      if ('error' in memo) return memo.error
      if ('replay' in memo) return memo.replay
      const found = requestContext.current.sessions.find((session) => session.id === params.sessionId && (requestContext.readAll || session.cashierId === requestContext.cashierId))
      if (!found) return respondWith(404, false, SESSION_NOT_FOUND, null)
      if (!body) return invalidResponse(['body: Debe ser un objeto JSON'])
      const errors = unknownFields(body, ['countedCash', 'notes', 'version'])
      const { countedCash, notes, version } = body
      if (typeof countedCash !== 'string' || !NORMALIZED_MONEY.test(countedCash)) errors.push('countedCash: Debe ser un monto ≥ 0 con 2 decimales')
      if (notes !== undefined && notes !== null && (typeof notes !== 'string' || notes.trim().length > NOTES_MAX)) errors.push(`notes: No debe superar ${NOTES_MAX} caracteres`)
      if (!isVersion(version)) errors.push('version: Es obligatorio y debe ser un entero')
      if (errors.length > 0) return invalidResponse(errors)
      // Another cashier's current shift may be collecting.
      const inUse = found.cashierId !== requestContext.cashierId && found.expiresAt !== null && !isExpired(found, now())
      if (found.status !== 'OPEN' || inUse || version !== found.version) return maskedConflict()
      const expected = totalsOf(found).expectedCash
      const difference = cashDifference(countedCash as string, expected) as string
      const text = typeof notes === 'string' ? notes.trim() : ''
      if (closingNotesRequired(difference) && text === '') return invalidResponse([`notes: ${NOTES_REQUIRED}`])
      Object.assign(found, {
        status: 'CLOSED', countedCash, difference, closedAt: now().toISOString(), closedBy: user, notes: text || null, version: found.version + 1,
      })
      return storeCreated(requestContext.current, memo.id, 200, 'Caja cerrada', toSession(found, now()))
    }),
    http.post(`${base}/cash-sessions/:sessionId/collections`, async ({ params, request }) => {
      await delay(latencyMs)
      const requestContext = resolveContext(request, params.companyId)
      if ('error' in requestContext) return requestContext.error
      const body = asObject(await request.json().catch(() => null))
      const memo = findRemembered(requestContext.current, 'collect', request.headers.get('Idempotency-Key'))
      if ('error' in memo) return memo.error
      if ('replay' in memo) return memo.replay
      // This creation waits for accounts receivable: the same key in progress does not record another collection.
      if (inflight.has(memo.id)) return maskedConflict()
      inflight.add(memo.id)
      try {
        return await collectPayment(requestContext, memo.id, body, params.sessionId)
      } finally {
        inflight.delete(memo.id)
      }
    }),
  ]

  async function collectPayment(context: { companyId: number; current: CompanyStore; userKey: string; cashierId: string }, memoId: string,
    body: Record<string, unknown> | null, sessionId: unknown) {
      const session = context.current.sessions.find((session) => session.id === sessionId && session.cashierId === context.cashierId)
      if (!session) return respondWith(404, false, SESSION_NOT_FOUND, null)
      if (!body) return invalidResponse(['body: Debe ser un objeto JSON'])
      const errors = unknownFields(body, ['invoiceId', 'invoiceVersion', 'tenders', 'notes', 'sessionVersion'])
      if (!isVersion(body.invoiceVersion)) errors.push('invoiceVersion: Es obligatorio y debe ser un entero')
      if (!isVersion(body.sessionVersion)) errors.push('sessionVersion: Es obligatorio y debe ser un entero')
      const rawTenders = Array.isArray(body.tenders) ? body.tenders.map(asObject) : null
      if (!rawTenders || rawTenders.some((rawTender) => !rawTender)) errors.push('tenders: Debe ser una lista de medios de pago')
      const tenders = (rawTenders ?? []).filter((rawTender) => rawTender !== null).map((rawTender) => ({
        method: rawTender.method as TenderMethod, account: typeof rawTender.account === 'string' ? rawTender.account : '', amount: typeof rawTender.amount === 'string' ? rawTender.amount : '',
        reference: typeof rawTender.reference === 'string' ? rawTender.reference : '',
      }))
      for (const [index, tender] of (rawTenders ?? []).entries()) if (tender) errors.push(...unknownFields(tender, ['method', 'account', 'amount', 'reference']).map((unknownField) => `tenders[${index}].${unknownField}`))
      tenders.forEach((tender, index) => { if (!TENDER_METHODS.includes(tender.method)) errors.push(`tenders[${index}].method: Valor no permitido. Valores: ${TENDER_METHODS.join(', ')}`) })
      const notes = typeof body.notes === 'string' ? body.notes : ''
      if (errors.length > 0) return invalidResponse(errors)
      const invoiceId = String(body.invoiceId ?? '')
      if (!UUID.test(invoiceId)) return invalidResponse(['invoiceId: Debe ser un UUID'])
      const headers = { Authorization: context.userKey, 'Content-Type': 'application/json' }
      const receivableUrl = `${apiBaseUrl}/companies/${context.companyId}/receivables/${invoiceId}`
      const read = await fetch(receivableUrl, { headers })
      if (read.status === 404) return respondWith(404, false, 'La cuenta por cobrar no existe en la empresa', null)
      if (!read.ok) return respondWith(read.status, false, 'No se pudo leer la cuenta por cobrar', null)
      const invoice = (await read.json() as { data: ReceivableDetail }).data
      // The conflict is decided before the balance: with the invoice already paid, the reason is the 409, not the amount.
      if (session.status !== 'OPEN' || isExpired(session, now()) || body.sessionVersion !== session.version || toCents(invoice.balance) === 0n
        || body.invoiceVersion !== invoice.invoiceVersion) return maskedConflict()
      const check = validateCollection(invoice.balance, tenders, notes)
      if (!check.valid) {
        const lineErrors = check.errors.lines.flatMap((line, index) => Object.entries(line).map(([field, message]) => `tenders[${index}].${field}: ${message}`))
        return invalidResponse([...(check.errors.tenders ? [`tenders: ${check.errors.tenders}`] : []), ...lineErrors, ...(check.errors.notes ? [`notes: ${check.errors.notes}`] : [])])
      }
      const totals = collectionTotals(invoice.balance, tenders)
      // One invoice payment per payment method with its applied amount: the change is deducted from the last cash one.
      const applied = appliedByTender(invoice.balance, tenders)
      const sent = toTenders(tenders).map((toTender) => ({ ...toTender, reference: toTender.reference ?? null }))
      const payments = sent.map((tender, index) => ({ ...tender, applied: toCents(applied[index]) }))
      const paymentIds: (string | null)[] = payments.map(() => null)
      let version = invoice.invoiceVersion
      let last: { balance: string; paymentStatus: 'PENDING' | 'PARTIAL' | 'PAID'; invoiceVersion: number } | null = null
      for (const [index, part] of payments.entries()) {
        if (part.applied === 0n) continue
        const paid = await fetch(`${apiBaseUrl}/companies/${context.companyId}/invoices/${invoiceId}/payments`, {
          method: 'POST', headers: { ...headers, 'Idempotency-Key': crypto.randomUUID() },
          body: JSON.stringify({
            amount: fromCents(part.applied), paymentDate: todayIso(now()), method: part.method, account: part.account, reference: part.reference,
            notes: notes.trim() || null, invoiceVersion: version,
          }),
        })
        const json = await paid.json().catch(() => null) as { message?: string; data: unknown } | null
        if (!paid.ok) return respondWith(paid.status, false, json?.message ?? 'No se pudo registrar el pago', json?.data ?? null)
        const result = json?.data as { balance: string; paymentStatus: 'PENDING' | 'PARTIAL' | 'PAID'; invoiceVersion: number; payment?: { id: string } }
        paymentIds[index] = result.payment?.id ?? null
        version = result.invoiceVersion
        last = { balance: result.balance, paymentStatus: result.paymentStatus, invoiceVersion: result.invoiceVersion }
      }
      const collection: Collection = {
        id: crypto.randomUUID(), number: `RCJ-${padNumber(context.current.nextCollection++, 6)}`, invoiceId,
        invoiceNumber: invoice.invoiceNumber, customerName: invoice.customerName, received: totals.received, applied: totals.applied,
        change: totals.change, tenders: sent.map(({ method, amount, reference }, index) => ({ method, amount, reference, paymentId: paymentIds[index] })), notes: notes.trim() || null,
        createdAt: now().toISOString(),
      }
      session.collections.push(collection)
      session.version += 1
      const response: CreateCollectionResponse = {
        collection,
        invoice: last ?? { balance: invoice.balance, paymentStatus: invoice.paymentStatus, invoiceVersion: invoice.invoiceVersion },
        session: { totals: totalsOf(session), version: session.version },
      }
      return storeCreated(context.current, memoId, 201, 'Cobro registrado correctamente', response)
  }
}

