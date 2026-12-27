import { delay, http } from 'msw'
import {
  appliedByTender, cashDifference, closingNotesRequired, collectionTotals, NOTES_MAX, NOTES_REQUIRED, toTenders, validateCollection,
} from '@/features/cash/model/cashMath'
import {
  SESSION_STATUSES, TENDER_METHODS, type CashSession, type CashSessionDetail, type Collection, type CreateCollectionResponse,
  type SessionTotals, type TenderMethod,
} from '@/features/cash/model/types'
import { extensionLimit, hoursRange, MAX_HOURS, plusHours } from '@/features/cash/model/sessionTime'
import type { ReceivableDetail } from '@/features/receivables/model/types'
import { apiBaseUrl } from '@/shared/config/env'
import { todayIso } from '@/shared/lib/businessDate'
import { addMoney, fromCents, subtractMoney, toCents } from '@/shared/lib/decimal'
import { NORMALIZED_MONEY } from '@/shared/lib/money'
import { companyOf, dateParam, enumParam, maskedConflict, MOCK_LATENCY_MS, queryInt, respond } from './support'

/**
 * Backend simulado de caja y cobros (docs/cash-api.md del backend): para los tests (MSW en Node) y, con VITE_MOCK_CASH,
 * en el navegador.
 *
 * Solo simula los turnos: **no** responde `/receivables`. Las facturas son las de cuentas por cobrar (billing-service real
 * o su mock) y cada cobro se registra como el backend: un `POST /invoices/{id}/payments` por medio con importe
 * aplicado, con el cambio descontado del **último** efectivo, reenviando el token. Los turnos son por usuario (el token
 * de la petición) y empresa; cada usuario empieza con un turno cerrado previo con diferencia negativa, y la empresa con
 * uno de otra cajera. Sin `readAll` (`CASH_SESSIONS_READ`), el listado y el detalle se limitan a los turnos propios,
 * `cashierId` se ignora y un turno ajeno responde 404. Aplica todas las reglas del contrato: un turno abierto por
 * usuario, excedente frente al efectivo, referencias, propiedades desconocidas (400), 409 enmascarado e idempotencia
 * por `Idempotency-Key`. La hora sale de `now` (inyectable).
 */

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
export const MOCK_CASHIER = 'Usuario de prueba'
/** La cajera del turno ajeno sembrado en cada empresa. */
export const OTHER_CASHIER = 'Luisa Gómez'
export const OTHER_CASHIER_ID = '00000000-0000-4000-e000-000000000001'
export const NO_OPEN_SESSION = 'No tienes un turno de caja abierto'
export const SESSION_NOT_FOUND = 'El turno de caja no existe en la empresa'

/** `expired` y los totales se derivan al responder. */
type Session = Omit<CashSession, 'totals' | 'expired'> & { collections: Collection[] }
type CompanyStore = {
  sessions: Session[]
  /** Usuarios ya sembrados (con su turno cerrado previo). */
  seeded: Set<string>
  /** Token → id del usuario (UUID). */
  users: Map<string, string>
  nextSession: number
  nextCollection: number
  /** `método:clave` → respuesta del primer intento con ella. */
  idempotency: Map<string, { status: number; data: unknown }>
}

const store = new Map<number, CompanyStore>()
/** Claves de cobro en curso. */
const inflight = new Set<string>()
const pad = (n: number, width: number) => String(n).padStart(width, '0')

function companyStore(companyId: number): CompanyStore {
  let current = store.get(companyId)
  if (!current) {
    current = { sessions: [], seeded: new Set(), users: new Map(), nextSession: 1, nextCollection: 1, idempotency: new Map() }
    store.set(companyId, current)
  }
  return current
}

/** Turno abierto de otra cajera (para los tests). `expiresAt: null` = abierto antes de pedir la duración. */
export function addOtherOpenSession(companyId: number, openedAt: Date, expiresAt: Date | null): string {
  const current = companyStore(companyId)
  const id = crypto.randomUUID()
  current.sessions.push({
    id, number: `CAJ-${pad(900 + current.sessions.length, 6)}`, cashierId: OTHER_CASHIER_ID, openedBy: OTHER_CASHIER, openedAt: openedAt.toISOString(),
    expiresAt: expiresAt?.toISOString() ?? null, openingFloat: '1000.00', status: 'OPEN', version: 0, countedCash: null, difference: null,
    closedAt: null, closedBy: null, notes: null, collections: [],
  })
  return id
}

/** Vacía la memoria (entre tests). */
export function resetCashMock(): void {
  store.clear()
}

// === Derivados ===

function totalsOf(s: Session): SessionTotals {
  const tenders = s.collections.flatMap((c) => c.tenders)
  const cash = addMoney(...tenders.filter((t) => t.method === 'CASH').map((t) => t.amount))
  const cashChange = addMoney(...s.collections.map((c) => c.change))
  const netCash = subtractMoney(cash, cashChange)
  return {
    collected: addMoney(...s.collections.map((c) => c.applied)), cash, cashChange, netCash,
    otherMethods: addMoney(...tenders.filter((t) => t.method !== 'CASH').map((t) => t.amount)),
    expectedCash: addMoney(s.openingFloat, netCash), count: s.collections.length, cashSales: '0.00', cashRefunds: '0.00',
  }
}

const isExpired = (s: Session, now: Date) => s.status === 'OPEN' && s.expiresAt !== null && now.getTime() >= Date.parse(s.expiresAt)
const toSession = (session: Session, now: Date): CashSession => {
  const { collections, ...s } = session
  return { ...s, expired: isExpired(session, now), totals: totalsOf({ ...s, collections }) }
}
const toDetail = (s: Session, now: Date): CashSessionDetail => ({ ...toSession(s, now), collections: [...s.collections].reverse(), sales: [], refunds: [] })

const sessionNumber = (n: number) => `CAJ-${pad(n, 6)}`

/** Turno cerrado previo del usuario: un cobro en efectivo y un faltante de RD$ 150.00. */
function seedUser(current: CompanyStore, userKey: string, user: string, now: Date) {
  if (current.seeded.has(userKey)) return
  const first = current.seeded.size === 0
  current.seeded.add(userKey)
  const openedAt = new Date(now.getTime() - 26 * 3_600_000).toISOString()
  const closedAt = new Date(now.getTime() - 17 * 3_600_000).toISOString()
  const n = current.nextSession++
  const collection: Collection = {
    id: crypto.randomUUID(), number: `RCJ-${pad(current.nextCollection++, 6)}`, invoiceId: '00000000-0000-4000-c000-000000000000',
    invoiceNumber: 'FAC-000001', customerName: 'Cliente de contado', received: '1500.00', applied: '1500.00', change: '0.00',
    tenders: [{ method: 'CASH', amount: '1500.00', reference: null }], notes: null, createdAt: openedAt,
  }
  const session: Session = {
    id: crypto.randomUUID(), number: sessionNumber(n), cashierId: userId(current, userKey), openedBy: user, openedAt, expiresAt: plusHours(Date.parse(openedAt), 10), openingFloat: '2000.00',
    status: 'CLOSED', version: 3, countedCash: '3350.00', difference: '-150.00', closedAt, closedBy: user,
    notes: 'Faltante por cambio mal entregado', collections: [collection],
  }
  current.sessions.push(session)
  if (first) seedOther(current, now)
}

/** Turno cerrado de otra cajera, de hace dos días, que cuadró. */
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

const invalid = (errors: readonly string[]) => respond(400, false, 'Error de validación', errors.join('; '))

function unknownFields(body: Record<string, unknown>, allowed: readonly string[]): string[] {
  return Object.keys(body).filter((k) => !allowed.includes(k)).map((k) => `${k}: campo no permitido`)
}

const asObject = (raw: unknown) => (raw !== null && typeof raw === 'object' && !Array.isArray(raw) ? raw as Record<string, unknown> : null)
const isHours = (v: unknown) => typeof v === 'number' && Number.isInteger(v) && v >= 1 && v <= MAX_HOURS
const isVersion = (v: unknown): v is number => typeof v === 'number' && Number.isInteger(v) && v >= 0

type Options = {
  latencyMs?: number
  now?: () => Date
  user?: string
  /** El usuario tiene `CASH_SESSIONS_READ`: ve los turnos de todos. Por defecto, sí. */
  readAll?: boolean | ((request: Request) => boolean)
}

export function createCashHandlers({ latencyMs = MOCK_LATENCY_MS, now = () => new Date(), user = MOCK_CASHIER, readAll = true }: Options = {}) {
  const base = `${apiBaseUrl}/companies/:companyId`

  /** Empresa, usuario (por su token) y almacén; o la respuesta de error. */
  function context(request: Request, rawCompanyId: unknown) {
    const companyId = companyOf(request, rawCompanyId)
    if (typeof companyId !== 'number') return { error: companyId } as const
    const userKey = request.headers.get('Authorization') ?? ''
    const current = companyStore(companyId)
    seedUser(current, userKey, user, now())
    const all = typeof readAll === 'function' ? readAll(request) : readAll
    return { companyId, current, userKey, cashierId: userId(current, userKey), readAll: all } as const
  }

  /** Mismo método y clave → la primera respuesta. */
  function remembered(current: CompanyStore, scope: string, key: string | null) {
    if (!key || !UUID.test(key)) return { error: invalid(['Idempotency-Key: Es obligatorio y debe ser un UUID']) } as const
    const hit = current.idempotency.get(`${scope}:${key}`)
    return hit ? { replay: respond(hit.status, true, 'Operación repetida', hit.data) } as const : { id: `${scope}:${key}` } as const
  }

  function store201(current: CompanyStore, id: string, status: number, message: string, data: unknown) {
    current.idempotency.set(id, { status, data })
    return respond(status, true, message, data)
  }

  return [
    // --- Turnos ---
    http.get(`${base}/cash-sessions/current`, async ({ params, request }) => {
      await delay(latencyMs)
      const ctx = context(request, params.companyId)
      if ('error' in ctx) return ctx.error
      const open = ctx.current.sessions.find((s) => s.cashierId === ctx.cashierId && s.status === 'OPEN')
      return open ? respond(200, true, 'Turno de caja obtenido', toSession(open, now())) : respond(404, false, NO_OPEN_SESSION, null)
    }),
    http.get(`${base}/cash-sessions`, async ({ params, request }) => {
      await delay(latencyMs)
      const ctx = context(request, params.companyId)
      if ('error' in ctx) return ctx.error
      const url = new URL(request.url)
      const errors: string[] = []
      const status = enumParam(url, 'status', SESSION_STATUSES, errors)
      const from = dateParam(url, 'from', errors)
      const to = dateParam(url, 'to', errors)
      if (from && to && from > to) errors.push('from: Debe ser anterior o igual a to')
      // Sin CASH_SESSIONS_READ, solo los propios y `cashierId` se ignora.
      const cashierId = ctx.readAll ? url.searchParams.get('cashierId') || undefined : ctx.cashierId
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalid(errors)
      const rows = ctx.current.sessions
        .filter((s) => (!status || s.status === status) && (!cashierId || s.cashierId === cashierId))
        .filter((s) => { const day = todayIso(new Date(s.openedAt)); return (!from || day >= from) && (!to || day <= to) })
        .sort((a, b) => b.openedAt.localeCompare(a.openedAt) || b.number.localeCompare(a.number))
        .map((s) => toSession(s, now()))
      return respond(200, true, 'Turnos obtenidos', {
        items: rows.slice(page * size, (page + 1) * size), page, size, totalElements: rows.length, totalPages: Math.ceil(rows.length / size),
      })
    }),
    http.get(`${base}/cash-sessions/:sessionId`, async ({ params, request }) => {
      await delay(latencyMs)
      const ctx = context(request, params.companyId)
      if ('error' in ctx) return ctx.error
      // Uno ajeno, sin CASH_SESSIONS_READ, responde como uno inexistente.
      const found = ctx.current.sessions.find((s) => s.id === params.sessionId && (ctx.readAll || s.cashierId === ctx.cashierId))
      return found ? respond(200, true, 'Turno de caja obtenido', toDetail(found, now())) : respond(404, false, SESSION_NOT_FOUND, null)
    }),
    http.post(`${base}/cash-sessions`, async ({ params, request }) => {
      await delay(latencyMs)
      const ctx = context(request, params.companyId)
      if ('error' in ctx) return ctx.error
      const body = asObject(await request.json().catch(() => null))
      // Desde aquí no hay `await`: dos peticiones con la misma clave no pueden cruzarse.
      const memo = remembered(ctx.current, 'open', request.headers.get('Idempotency-Key'))
      if ('error' in memo) return memo.error
      if ('replay' in memo) return memo.replay
      if (!body) return invalid(['body: Debe ser un objeto JSON'])
      const errors = unknownFields(body, ['openingFloat', 'durationHours'])
      const { openingFloat, durationHours } = body
      if (typeof openingFloat !== 'string' || !NORMALIZED_MONEY.test(openingFloat)) errors.push('openingFloat: Debe ser un monto ≥ 0 con 2 decimales')
      if (!isHours(durationHours)) errors.push(`durationHours: ${hoursRange(MAX_HOURS)}`)
      if (errors.length > 0) return invalid(errors)
      const openedAt = now()
      if (ctx.current.sessions.some((s) => s.cashierId === ctx.cashierId && s.status === 'OPEN')) return maskedConflict()
      const session: Session = {
        id: crypto.randomUUID(), number: sessionNumber(ctx.current.nextSession++), cashierId: ctx.cashierId, openedBy: user,
        openedAt: openedAt.toISOString(), expiresAt: plusHours(openedAt.getTime(), durationHours as number), openingFloat: openingFloat as string, status: 'OPEN', version: 0, countedCash: null,
        difference: null, closedAt: null, closedBy: null, notes: null, collections: [],
      }
      ctx.current.sessions.push(session)
      return store201(ctx.current, memo.id, 201, 'Caja abierta', toSession(session, now()))
    }),
    // Sin Idempotency-Key: la versión impide sumar las horas dos veces.
    http.post(`${base}/cash-sessions/:sessionId/extend`, async ({ params, request }) => {
      await delay(latencyMs)
      const ctx = context(request, params.companyId)
      if ('error' in ctx) return ctx.error
      const body = asObject(await request.json().catch(() => null))
      const found = ctx.current.sessions.find((s) => s.id === params.sessionId && s.cashierId === ctx.cashierId)
      if (!found) return respond(404, false, SESSION_NOT_FOUND, null)
      if (!body) return invalid(['body: Debe ser un objeto JSON'])
      const errors = unknownFields(body, ['hours', 'version'])
      if (!isHours(body.hours)) errors.push(`hours: ${hoursRange(MAX_HOURS)}`)
      if (!isVersion(body.version)) errors.push('version: Es obligatorio y debe ser un entero')
      if (errors.length > 0) return invalid(errors)
      if (found.status !== 'OPEN' || found.expiresAt === null || isExpired(found, now()) || body.version !== found.version) return maskedConflict()
      if ((body.hours as number) > extensionLimit(found.expiresAt, now().getTime())) return invalid(['hours: El turno no puede vencer a más de 12 horas de ahora'])
      found.expiresAt = plusHours(Date.parse(found.expiresAt), body.hours as number)
      found.version += 1
      return respond(200, true, 'Turno extendido correctamente', toSession(found, now()))
    }),
    http.post(`${base}/cash-sessions/:sessionId/close`, async ({ params, request }) => {
      await delay(latencyMs)
      const ctx = context(request, params.companyId)
      if ('error' in ctx) return ctx.error
      const body = asObject(await request.json().catch(() => null))
      const memo = remembered(ctx.current, 'close', request.headers.get('Idempotency-Key'))
      if ('error' in memo) return memo.error
      if ('replay' in memo) return memo.replay
      const found = ctx.current.sessions.find((s) => s.id === params.sessionId && (ctx.readAll || s.cashierId === ctx.cashierId))
      if (!found) return respond(404, false, SESSION_NOT_FOUND, null)
      if (!body) return invalid(['body: Debe ser un objeto JSON'])
      const errors = unknownFields(body, ['countedCash', 'notes', 'version'])
      const { countedCash, notes, version } = body
      if (typeof countedCash !== 'string' || !NORMALIZED_MONEY.test(countedCash)) errors.push('countedCash: Debe ser un monto ≥ 0 con 2 decimales')
      if (notes !== undefined && notes !== null && (typeof notes !== 'string' || notes.trim().length > NOTES_MAX)) errors.push(`notes: No debe superar ${NOTES_MAX} caracteres`)
      if (!isVersion(version)) errors.push('version: Es obligatorio y debe ser un entero')
      if (errors.length > 0) return invalid(errors)
      // El turno vigente de otro cajero puede estar cobrando.
      const inUse = found.cashierId !== ctx.cashierId && found.expiresAt !== null && !isExpired(found, now())
      if (found.status !== 'OPEN' || inUse || version !== found.version) return maskedConflict()
      const expected = totalsOf(found).expectedCash
      const difference = cashDifference(countedCash as string, expected) as string
      const text = typeof notes === 'string' ? notes.trim() : ''
      if (closingNotesRequired(difference) && text === '') return invalid([`notes: ${NOTES_REQUIRED}`])
      Object.assign(found, {
        status: 'CLOSED', countedCash, difference, closedAt: now().toISOString(), closedBy: user, notes: text || null, version: found.version + 1,
      })
      return store201(ctx.current, memo.id, 200, 'Caja cerrada', toSession(found, now()))
    }),
    http.post(`${base}/cash-sessions/:sessionId/collections`, async ({ params, request }) => {
      await delay(latencyMs)
      const ctx = context(request, params.companyId)
      if ('error' in ctx) return ctx.error
      const body = asObject(await request.json().catch(() => null))
      const memo = remembered(ctx.current, 'collect', request.headers.get('Idempotency-Key'))
      if ('error' in memo) return memo.error
      if ('replay' in memo) return memo.replay
      // Este alta espera a cuentas por cobrar: la misma clave en curso no registra otro cobro.
      if (inflight.has(memo.id)) return maskedConflict()
      inflight.add(memo.id)
      try {
        return await collect(ctx, memo.id, body, params.sessionId)
      } finally {
        inflight.delete(memo.id)
      }
    }),
  ]

  async function collect(ctx: { companyId: number; current: CompanyStore; userKey: string; cashierId: string }, memoId: string,
    body: Record<string, unknown> | null, sessionId: unknown) {
      const session = ctx.current.sessions.find((s) => s.id === sessionId && s.cashierId === ctx.cashierId)
      if (!session) return respond(404, false, SESSION_NOT_FOUND, null)
      if (!body) return invalid(['body: Debe ser un objeto JSON'])
      const errors = unknownFields(body, ['invoiceId', 'invoiceVersion', 'tenders', 'notes', 'sessionVersion'])
      if (!isVersion(body.invoiceVersion)) errors.push('invoiceVersion: Es obligatorio y debe ser un entero')
      if (!isVersion(body.sessionVersion)) errors.push('sessionVersion: Es obligatorio y debe ser un entero')
      const rawTenders = Array.isArray(body.tenders) ? body.tenders.map(asObject) : null
      if (!rawTenders || rawTenders.some((t) => !t)) errors.push('tenders: Debe ser una lista de medios de pago')
      const tenders = (rawTenders ?? []).filter((t) => t !== null).map((t) => ({
        method: t.method as TenderMethod, account: typeof t.account === 'string' ? t.account : '', amount: typeof t.amount === 'string' ? t.amount : '',
        reference: typeof t.reference === 'string' ? t.reference : '',
      }))
      for (const [i, t] of (rawTenders ?? []).entries()) if (t) errors.push(...unknownFields(t, ['method', 'account', 'amount', 'reference']).map((e) => `tenders[${i}].${e}`))
      tenders.forEach((t, i) => { if (!TENDER_METHODS.includes(t.method)) errors.push(`tenders[${i}].method: Valor no permitido. Valores: ${TENDER_METHODS.join(', ')}`) })
      const notes = typeof body.notes === 'string' ? body.notes : ''
      if (errors.length > 0) return invalid(errors)
      const invoiceId = String(body.invoiceId ?? '')
      if (!UUID.test(invoiceId)) return invalid(['invoiceId: Debe ser un UUID'])
      const headers = { Authorization: ctx.userKey, 'Content-Type': 'application/json' }
      const receivableUrl = `${apiBaseUrl}/companies/${ctx.companyId}/receivables/${invoiceId}`
      const read = await fetch(receivableUrl, { headers })
      if (read.status === 404) return respond(404, false, 'La cuenta por cobrar no existe en la empresa', null)
      if (!read.ok) return respond(read.status, false, 'No se pudo leer la cuenta por cobrar', null)
      const invoice = (await read.json() as { data: ReceivableDetail }).data
      // El conflicto se decide antes que el saldo: con la factura ya pagada, el motivo es el 409, no el monto.
      if (session.status !== 'OPEN' || isExpired(session, now()) || body.sessionVersion !== session.version || toCents(invoice.balance) === 0n
        || body.invoiceVersion !== invoice.invoiceVersion) return maskedConflict()
      const check = validateCollection(invoice.balance, tenders, notes)
      if (!check.valid) {
        const lineErrors = check.errors.lines.flatMap((l, i) => Object.entries(l).map(([field, message]) => `tenders[${i}].${field}: ${message}`))
        return invalid([...(check.errors.tenders ? [`tenders: ${check.errors.tenders}`] : []), ...lineErrors, ...(check.errors.notes ? [`notes: ${check.errors.notes}`] : [])])
      }
      const totals = collectionTotals(invoice.balance, tenders)
      // Un pago de factura por medio con su importe aplicado: el cambio se descuenta del último efectivo.
      const applied = appliedByTender(invoice.balance, tenders)
      const sent = toTenders(tenders).map((t) => ({ ...t, reference: t.reference ?? null }))
      const payments = sent.map((t, i) => ({ ...t, applied: toCents(applied[i]) }))
      const paymentIds: (string | null)[] = payments.map(() => null)
      let version = invoice.invoiceVersion
      let last: { balance: string; paymentStatus: 'PENDING' | 'PARTIAL' | 'PAID'; invoiceVersion: number } | null = null
      for (const [i, p] of payments.entries()) {
        if (p.applied === 0n) continue
        const paid = await fetch(`${apiBaseUrl}/companies/${ctx.companyId}/invoices/${invoiceId}/payments`, {
          method: 'POST', headers: { ...headers, 'Idempotency-Key': crypto.randomUUID() },
          body: JSON.stringify({
            amount: fromCents(p.applied), paymentDate: todayIso(now()), method: p.method, account: p.account, reference: p.reference,
            notes: notes.trim() || null, invoiceVersion: version,
          }),
        })
        const json = await paid.json().catch(() => null) as { message?: string; data: unknown } | null
        if (!paid.ok) return respond(paid.status, false, json?.message ?? 'No se pudo registrar el pago', json?.data ?? null)
        const result = json?.data as { balance: string; paymentStatus: 'PENDING' | 'PARTIAL' | 'PAID'; invoiceVersion: number; payment?: { id: string } }
        paymentIds[i] = result.payment?.id ?? null
        version = result.invoiceVersion
        last = { balance: result.balance, paymentStatus: result.paymentStatus, invoiceVersion: result.invoiceVersion }
      }
      const collection: Collection = {
        id: crypto.randomUUID(), number: `RCJ-${pad(ctx.current.nextCollection++, 6)}`, invoiceId,
        invoiceNumber: invoice.invoiceNumber, customerName: invoice.customerName, received: totals.received, applied: totals.applied,
        change: totals.change, tenders: sent.map(({ method, amount, reference }, i) => ({ method, amount, reference, paymentId: paymentIds[i] })), notes: notes.trim() || null,
        createdAt: now().toISOString(),
      }
      session.collections.push(collection)
      session.version += 1
      const response: CreateCollectionResponse = {
        collection,
        invoice: last ?? { balance: invoice.balance, paymentStatus: invoice.paymentStatus, invoiceVersion: invoice.invoiceVersion },
        session: { totals: totalsOf(session), version: session.version },
      }
      return store201(ctx.current, memoId, 201, 'Cobro registrado correctamente', response)
  }
}

