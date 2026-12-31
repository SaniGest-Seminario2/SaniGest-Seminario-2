import { delay, http, HttpResponse } from 'msw'
import type { StockTransfer, StockTransferLine, StockTransferStatus, TransferDraft, TransferQuantity } from '@/features/inventory/api/transfersApi'
import { pendingOf, pendingSerials, TRANSFER_STATUSES } from '@/features/inventory/model/transfers'
import { apiBaseUrl } from '@/shared/config/env'
import { addQuantities, compareQuantities } from '@/shared/lib/quantity'
import { companyOf, enumParam, maskedConflict, NOT_FOUND, queryInt, respond } from './support'

/** Simulated transfers between warehouses, with the server's rules and error codes. The stock belongs to the products mock. */

export type TransferDocument = Pick<StockTransfer, 'id' | 'number'>
export type StockOfTransfers = {
  /** Null if the product does not exist or its stock is not tracked. */
  product: (companyId: number, id: string) => Pick<StockTransferLine, 'productName' | 'sku' | 'unit'> | null
  /** Null if the product has no serial numbers. In transit they are nowhere: `warehouseId` null. */
  serials: (companyId: number, productId: string) => {
    isIn: (warehouseId: string, serial: string) => boolean
    place: (serials: readonly string[], warehouseId: string | null) => void
  } | null
  isActive: (companyId: number, warehouseId: string) => boolean
  available: (companyId: number, warehouseId: string, productId: string) => string
  /** `quantity` with its sign. What is in transit has already been updated. */
  move: (companyId: number, warehouseId: string, productId: string, quantity: string, document: TransferDocument) => void
  /** Takes the units out of the company; it returns the number of the adjustment. */
  lose: (companyId: number, warehouseId: string, lines: readonly TransferQuantity[], reason: string) => string
}

const transfers = new Map<number, StockTransfer[]>()
/** Transfer done with each idempotency key. */
const byKey = new Map<string, string>()

const transfersOf = (companyId: number) => transfers.get(companyId) ?? []

/** Units of a product that have left a warehouse and have not reached the other one. */
export const inTransitOf = (companyId: number, productId: string) => addQuantities('0', ...transfersOf(companyId)
  .filter((r) => r.status === 'IN_TRANSIT').flatMap((r) => r.lines).filter((l) => l.productId === productId).map(pendingOf))

export function resetStockTransfersMock(): void {
  transfers.clear()
  byKey.clear()
}

type Body = Partial<TransferDraft> & { version?: number; reason?: string }

export function createStockTransferHandlers(stock: StockOfTransfers, latencyMs: number) {
  const collection = `${apiBaseUrl}/companies/:companyId/inventory/transfers`
  /** Like the gateway: `field: code(param=value)`, also taken apart. */
  const invalid = (problems: string[]) => HttpResponse.json({
    success: false, message: 'Validation error', data: problems.join('; '),
    errors: problems.map((problem) => {
      const [, field, code, name, value] = /^(.+?): (\w+)(?:\((\w+)=(.*)\))?$/.exec(problem) ?? []
      return { field, code, params: name ? { [name]: value } : {}, message: code }
    }),
  }, { status: 400 })
  const save = (companyId: number, next: StockTransfer) => {
    const rows = transfersOf(companyId)
    transfers.set(companyId, rows.some((r) => r.id === next.id) ? rows.map((r) => (r.id === next.id ? next : r)) : [next, ...rows])
    return next
  }

  function draftErrors(companyId: number, body: Body): string[] {
    const errors = body.fromWarehouseId === body.toWarehouseId ? ['toWarehouseId: transferSameWarehouse'] : []
    for (const field of ['fromWarehouseId', 'toWarehouseId'] as const) {
      if (!stock.isActive(companyId, body[field] ?? '')) errors.push(`${field}: warehouseInactive`)
    }
    body.lines?.forEach((l, i) => { if (!stock.product(companyId, l.productId)) errors.push(`lines[${i}].productId: stockNotTracked`) })
    return errors
  }
  const linesOf = (companyId: number, body: Body): StockTransferLine[] => (body.lines ?? []).map((l) => ({
    ...l, received: '0', lot: l.lot ?? null, serials: l.serials ?? [], receivedSerials: [], ...stock.product(companyId, l.productId) as Pick<StockTransferLine, 'productName' | 'sku' | 'unit'>,
  }))
  type Serials = NonNullable<ReturnType<StockOfTransfers['serials']>>
  /** Of the line `i`: as many as units, and all of them must be usable. */
  function serialsErrors(companyId: number, line: { productId: string }, i: number, quantity: string, serials: readonly string[], unusable: (serial: string, serials: Serials) => string | null) {
    const product = stock.serials(companyId, line.productId)
    if (!product) return []
    if (String(serials.length) !== quantity) return [`lines[${i}].serials: serialsMustMatch(quantity=${quantity})`]
    const wrong = serials.map((serial) => ({ serial, code: unusable(serial, product) })).find(({ code }) => code !== null)
    return wrong ? [`lines[${i}].serials: ${wrong.code}(serial=${wrong.serial})`] : []
  }
  const finished = (r: StockTransfer, now: string): StockTransfer =>
    (r.lines.every((l) => compareQuantities(pendingOf(l), '0') === 0) ? { ...r, status: 'RECEIVED', receivedAt: now } : r)

  const actions: Record<string, { from: StockTransferStatus; run: (companyId: number, r: StockTransfer, body: Body, now: string) => string[] }> = {
    send: {
      from: 'DRAFT',
      run: (companyId, r, _body, now) => {
        const errors = r.lines.flatMap((l, i) => {
          const available = stock.available(companyId, r.fromWarehouseId, l.productId)
          return compareQuantities(l.quantity, available) > 0 ? [`lines[${i}].quantity: transferNotAvailable(available=${available})`]
            : serialsErrors(companyId, l, i, l.quantity, l.serials, (serial, serials) => (serials.isIn(r.fromWarehouseId, serial) ? null : 'serialNotAvailable'))
        })
        if (errors.length > 0) return errors
        save(companyId, { ...r, status: 'IN_TRANSIT', sentAt: now })
        r.lines.forEach((l) => {
          stock.move(companyId, r.fromWarehouseId, l.productId, `-${l.quantity}`, r)
          stock.serials(companyId, l.productId)?.place(l.serials, null)
        })
        return []
      },
    },
    receive: {
      from: 'IN_TRANSIT',
      run: (companyId, r, { lines = [] }, now) => {
        const errors = lines.flatMap((arrived, i) => {
          const line = r.lines.find((l) => l.productId === arrived.productId)
          if (!line) return [`lines[${i}].productId: transferWithoutProduct`]
          return compareQuantities(arrived.quantity, pendingOf(line)) > 0 ? [`lines[${i}].quantity: transferNotPending(pending=${pendingOf(line)})`]
            : serialsErrors(companyId, line, i, arrived.quantity, arrived.serials ?? [], (serial) => (pendingSerials(line).includes(serial) ? null : 'serialNotInDocument'))
        })
        if (errors.length > 0) return errors
        const arrivedOf = (id: string) => lines.find((l) => l.productId === id)?.quantity ?? '0'
        const serialsOf = (id: string) => lines.find((l) => l.productId === id)?.serials ?? []
        save(companyId, finished({ ...r, lines: r.lines.map((l) => ({
          ...l, received: addQuantities(l.received, arrivedOf(l.productId)), receivedSerials: [...l.receivedSerials, ...serialsOf(l.productId)],
        })) }, now))
        lines.forEach((l) => {
          stock.move(companyId, r.toWarehouseId, l.productId, l.quantity, r)
          stock.serials(companyId, l.productId)?.place(l.serials ?? [], r.toWarehouseId)
        })
        return []
      },
    },
    close: {
      from: 'IN_TRANSIT',
      run: (companyId, r, { reason = '' }, now) => {
        const missing = r.lines.map((l) => ({ productId: l.productId, quantity: pendingOf(l), serials: pendingSerials(l) })).filter((l) => compareQuantities(l.quantity, '0') > 0)
        const closed: StockTransfer = { ...r, status: 'RECEIVED', closeReason: reason, receivedAt: now }
        save(companyId, closed)
        missing.forEach((l) => {
          stock.move(companyId, r.fromWarehouseId, l.productId, l.quantity, r)
          stock.serials(companyId, l.productId)?.place(l.serials, r.fromWarehouseId)
        })
        save(companyId, { ...closed, adjustmentNumber: stock.lose(companyId, r.fromWarehouseId, missing, reason) })
        return []
      },
    },
    cancel: { from: 'DRAFT', run: (companyId, r) => { save(companyId, { ...r, status: 'CANCELLED' }); return [] } },
  }

  return [
    http.get(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const errors: string[] = []
      const status = enumParam(url, 'status', TRANSFER_STATUSES, errors)
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalid(errors)
      const rows = transfersOf(companyId).filter((r) => !status || r.status === status)
      return respond(200, true, 'Transfers retrieved', {
        items: rows.slice(page * size, (page + 1) * size).map((r) => ({ ...r, lines: [] })), page, size,
        totalElements: rows.length, totalPages: Math.ceil(rows.length / size),
      })
    }),
    http.get(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = transfersOf(companyId).find((r) => r.id === params.id)
      return found ? respond(200, true, 'Transfer retrieved', found) : respond(404, false, NOT_FOUND, null)
    }),
    http.post(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key) return invalid(['Idempotency-Key: required'])
      const repeated = transfersOf(companyId).find((r) => r.id === byKey.get(key))
      if (repeated) return respond(201, true, 'Transfer created', repeated)
      const body = await request.json() as TransferDraft
      const errors = draftErrors(companyId, body)
      if (errors.length > 0) return invalid(errors)
      const id = crypto.randomUUID()
      byKey.set(key, id)
      return respond(201, true, 'Transfer created', save(companyId, {
        id, number: `TRA-${String(transfersOf(companyId).length + 1).padStart(6, '0')}`, fromWarehouseId: body.fromWarehouseId,
        toWarehouseId: body.toWarehouseId, status: 'DRAFT', notes: body.notes ?? null, closeReason: null, adjustmentNumber: null,
        createdAt: new Date().toISOString(), sentAt: null, receivedAt: null, version: 0, lineCount: body.lines.length, lines: linesOf(companyId, body),
      }))
    }),
    http.put(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body = await request.json() as TransferDraft & { version: number }
      const current = transfersOf(companyId).find((r) => r.id === params.id)
      if (!current) return respond(404, false, NOT_FOUND, null)
      if (body.version !== current.version) return maskedConflict()
      if (current.status !== 'DRAFT') return invalid(['status: transferNotDraft'])
      const errors = draftErrors(companyId, body)
      if (errors.length > 0) return invalid(errors)
      return respond(200, true, 'Transfer updated', save(companyId, {
        ...current, fromWarehouseId: body.fromWarehouseId, toWarehouseId: body.toWarehouseId, notes: body.notes ?? null,
        version: current.version + 1, lineCount: body.lines.length, lines: linesOf(companyId, body),
      }))
    }),
    http.post(`${collection}/:id/:action`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key) return invalid(['Idempotency-Key: required'])
      const find = () => transfersOf(companyId).find((r) => r.id === params.id)
      const current = find()
      const action = actions[String(params.action)]
      if (!current || !action) return respond(404, false, NOT_FOUND, null)
      if (byKey.has(key)) return respond(200, true, 'Transfer', current)
      const body = await request.json() as Body
      if (body.version !== current.version) return maskedConflict()
      if (current.status !== action.from) return invalid([`status: ${action.from === 'DRAFT' ? 'transferNotDraft' : 'transferNotInTransit'}`])
      const errors = action.run(companyId, { ...current, version: current.version + 1 }, body, new Date().toISOString())
      if (errors.length > 0) return invalid(errors)
      byKey.set(key, current.id)
      return respond(200, true, 'Transfer', find())
    }),
  ]
}
