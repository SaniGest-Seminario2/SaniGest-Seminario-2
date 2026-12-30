import { delay, http } from 'msw'
import { recurringSchema, toRecurringRequest } from '@/features/recurring-invoices/model/form'
import {
  RECURRING_STATUSES, type CreateRecurringRequest, type RecurringDetail, type RecurringSummary,
} from '@/features/recurring-invoices/model/types'
import { apiBaseUrl } from '@/shared/config/env'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { sumAmounts } from '@/shared/lib/decimal'
import { QUANTITY_MAX_DECIMALS } from '@/shared/lib/quantity'
import { findMockCustomer } from './customers'
import { createMockDraftFromRecurring } from './invoices'
import { linesOf, saleErrors, toFormLines } from './quotes'
import { companyOf, enumParam, fold, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respond, splitVersion } from './support'

/**
 * Simulated recurring invoices (the backend's docs/recurring-invoice-api.md): creation, edit, pause and list. It does
 * not create drafts as time passes; the active sample one already carries one. It is registered with
 * `VITE_MOCK_INVOICES`.
 */

type CompanyStore = { rows: RecurringDetail[]; keys: Map<string, string> }

const store = new Map<number, CompanyStore>()

const sampleId = (group: string, companyId: number, index: number) =>
  `00000000-0000-4000-${group}-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`
export const mockRecurringId = (companyId: number, index: number) => sampleId('c200', companyId, index)

export function resetRecurringInvoicesMock(): void {
  store.clear()
}

function build(companyId: number, request: CreateRecurringRequest) {
  const customer = findMockCustomer(companyId, request.customerId)
  const lines = linesOf(companyId, request.lines)
  return {
    customerId: request.customerId, customerName: customer?.fullName ?? 'Cliente', customerTaxId: customer?.taxId ?? null,
    frequency: request.frequency, nextDate: request.nextDate, endDate: request.endDate ?? null, creditDays: request.creditDays,
    notes: request.notes ?? null, incomeType: request.incomeType ?? 'OPERATIONS', lines, totals: sumAmounts(lines),
  }
}

function add(current: CompanyStore, companyId: number, request: CreateRecurringRequest, id: string): RecurringDetail {
  const now = new Date().toISOString()
  const created: RecurringDetail = {
    id, companyId, status: 'ACTIVE', ...build(companyId, request), lastInvoice: null, version: 0, createdAt: now, updatedAt: now,
  }
  current.rows.unshift(created)
  return created
}

/** 0 finished, 1 paused and 2 active, with a draft already created. */
function companyStore(companyId: number): CompanyStore {
  let current = store.get(companyId)
  if (!current) {
    current = { rows: [], keys: new Map() }
    const today = todayIso()
    const sample = (index: number, customer: number, product: number, request: Partial<CreateRecurringRequest>) =>
      add(current as CompanyStore, companyId, {
        customerId: sampleId('9000', companyId, customer), frequency: 'MONTHLY', nextDate: addDays(today, 20), creditDays: 0,
        lines: [{ productId: sampleId('a000', companyId, product), quantity: '1', unitPrice: '0.00', itbisRate: '18.00' }], ...request,
      }, mockRecurringId(companyId, index))
    Object.assign(sample(0, 1, 1, { endDate: addDays(today, -10) }), { status: 'FINISHED', nextDate: null })
    sample(1, 4, 2, { frequency: 'QUARTERLY' }).status = 'PAUSED'
    const active = sample(2, 0, 0, { creditDays: 15, notes: 'Iguala de asesoría' })
    active.lastInvoice = createMockDraftFromRecurring(companyId, active, addDays(today, -10))
    store.set(companyId, current)
  }
  return current
}

const toSummary = (r: RecurringDetail): RecurringSummary => ({
  id: r.id, status: r.status, customerName: r.customerName, frequency: r.frequency, nextDate: r.nextDate, total: r.totals.total,
})

function validate(companyId: number, raw: unknown): { errors: string[] } | { request: CreateRecurringRequest } {
  const body = (raw ?? {}) as Partial<CreateRecurringRequest>
  const parsed = recurringSchema(QUANTITY_MAX_DECIMALS).safeParse({
    customerId: body.customerId ?? '', frequency: body.frequency, nextDate: body.nextDate ?? '', endDate: body.endDate ?? '',
    paymentCondition: body.creditDays ? 'CREDIT' : 'CASH', creditDays: String(body.creditDays ?? 0), notes: body.notes ?? '',
    incomeType: body.incomeType ?? 'OPERATIONS',
    lines: toFormLines(body.lines),
  })
  const errors = saleErrors(companyId, body, parsed.error?.issues ?? [])
  return parsed.success && errors.length === 0 ? { request: toRecurringRequest(parsed.data) } : { errors }
}

const invalid = (errors: readonly string[]) => respond(400, false, 'Error de validación', errors.join('; '))

export function createRecurringInvoicesHandlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  const collection = `${apiBaseUrl}/companies/:companyId/recurring-invoices`

  /** Finds the route's one; `change` modifies it and answers with the result. */
  const onRecord = (change: (found: RecurringDetail, body: unknown, companyId: number) => Partial<RecurringDetail> | ReturnType<typeof respond>) =>
    async ({ params, request }: { params: Record<string, unknown>; request: Request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body: unknown = request.method === 'GET' ? null : await request.json().catch(() => null)
      const current = companyStore(companyId)
      const found = current.rows.find((r) => r.id === params.id)
      if (!found) return respond(404, false, NOT_FOUND, null)
      const result = change(found, body, companyId)
      if (result instanceof Response) return result
      const changed = Object.keys(result).length === 0 ? found
        : { ...found, ...result, version: found.version + 1, updatedAt: new Date().toISOString() }
      current.rows = current.rows.map((r) => (r === found ? changed : r))
      return respond(200, true, 'Factura recurrente obtenida', changed)
    }

  return [
    http.get(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const errors: string[] = []
      const status = enumParam(url, 'status', RECURRING_STATUSES, errors)
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalid(errors)
      const search = fold((url.searchParams.get('search') ?? '').trim())
      const rows = companyStore(companyId).rows.filter((r) => (!status || r.status === status) && fold(r.customerName).includes(search))
      return respond(200, true, 'Facturas recurrentes obtenidas', {
        items: rows.slice(page * size, (page + 1) * size).map(toSummary), page, size, totalElements: rows.length,
        totalPages: Math.ceil(rows.length / size),
      })
    }),
    http.post(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key) return invalid(['Idempotency-Key: Es obligatorio'])
      const body: unknown = await request.json().catch(() => null)
      const current = companyStore(companyId)
      const previous = current.rows.find((r) => r.id === current.keys.get(key))
      if (previous) return respond(201, true, 'Factura recurrente guardada correctamente', previous)
      const result = validate(companyId, body)
      if ('errors' in result) return invalid(result.errors)
      const created = add(current, companyId, result.request, crypto.randomUUID())
      current.keys.set(key, created.id)
      return respond(201, true, 'Factura recurrente guardada correctamente', created)
    }),
    http.get(`${collection}/:id`, onRecord(() => ({}))),
    http.put(`${collection}/:id`, onRecord((found, body, companyId) => {
      const { version, rest, errors } = splitVersion(body)
      const result = validate(companyId, rest)
      if ('errors' in result) return invalid([...result.errors, ...errors])
      if (version !== found.version) return maskedConflict()
      return { ...build(companyId, result.request), status: found.status === 'FINISHED' ? 'ACTIVE' : found.status }
    })),
    http.put(`${collection}/:id/status`, onRecord((found, body) => {
      const { status, version } = body as { status: 'ACTIVE' | 'PAUSED'; version: number }
      if (version !== found.version || found.status !== (status === 'PAUSED' ? 'ACTIVE' : 'PAUSED')) return maskedConflict()
      return { status }
    })),
  ]
}
