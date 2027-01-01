import { delay, http, HttpResponse } from 'msw'
import type { StockTransfer, StockTransferLine, StockTransferStatus, TransferDraft, TransferQuantity } from '@/types/inventory'
import { pendingOf, pendingSerials, TRANSFER_STATUSES } from '@/services/inventory/transfers'
import { apiBaseUrl } from '@/shared/config/env'
import { addQuantities, compareQuantities } from '@/shared/lib/quantity'
import { companyOf, enumParam, maskedConflict, NOT_FOUND, queryInt, respondWith } from './mockSupport'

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
  .filter((transfer) => transfer.status === 'IN_TRANSIT').flatMap((transfer) => transfer.lines).filter((line) => line.productId === productId).map(pendingOf))

export function resetStockTransfersMock(): void {
  transfers.clear()
  byKey.clear()
}

type TransferBody = Partial<TransferDraft> & { version?: number; reason?: string }

export function createStockTransferHandlers(stock: StockOfTransfers, latencyMs: number) {
  const collection = `${apiBaseUrl}/companies/:companyId/inventory/transfers`
  /** Like the gateway: `field: code(param=value)`, also taken apart. */
  const invalidResponse = (problems: string[]) => HttpResponse.json({
    success: false, message: 'Validation error', data: problems.join('; '),
    errors: problems.map((problem) => {
      const [, field, code, name, value] = /^(.+?): (\w+)(?:\((\w+)=(.*)\))?$/.exec(problem) ?? []
      return { field, code, params: name ? { [name]: value } : {}, message: code }
    }),
  }, { status: 400 })
  const saveTransfer = (companyId: number, next: StockTransfer) => {
    const rows = transfersOf(companyId)
    transfers.set(companyId, rows.some((row) => row.id === next.id) ? rows.map((row) => (row.id === next.id ? next : row)) : [next, ...rows])
    return next
  }

  function draftErrors(companyId: number, body: TransferBody): string[] {
    const errors = body.fromWarehouseId === body.toWarehouseId ? ['toWarehouseId: transferSameWarehouse'] : []
    for (const field of ['fromWarehouseId', 'toWarehouseId'] as const) {
      if (!stock.isActive(companyId, body[field] ?? '')) errors.push(`${field}: warehouseInactive`)
    }
    body.lines?.forEach((line, index) => { if (!stock.product(companyId, line.productId)) errors.push(`lines[${index}].productId: stockNotTracked`) })
    return errors
  }
  const linesOf = (companyId: number, body: TransferBody): StockTransferLine[] => (body.lines ?? []).map((line) => ({
    ...line, received: '0', lot: line.lot ?? null, serials: line.serials ?? [], receivedSerials: [], ...stock.product(companyId, line.productId) as Pick<StockTransferLine, 'productName' | 'sku' | 'unit'>,
  }))
  type SerialsByProduct = NonNullable<ReturnType<StockOfTransfers['serials']>>
  /** Of the line `i`: as many as units, and all of them must be usable. */
  function serialsErrors(companyId: number, line: { productId: string }, index: number, quantity: string, serials: readonly string[], unusable: (serial: string, serials: SerialsByProduct) => string | null) {
    const product = stock.serials(companyId, line.productId)
    if (!product) return []
    if (String(serials.length) !== quantity) return [`lines[${index}].serials: serialsMustMatch(quantity=${quantity})`]
    const wrong = serials.map((serial) => ({ serial, code: unusable(serial, product) })).find(({ code }) => code !== null)
    return wrong ? [`lines[${index}].serials: ${wrong.code}(serial=${wrong.serial})`] : []
  }
  const finishTransfer = (stockTransfer: StockTransfer, now: string): StockTransfer =>
    (stockTransfer.lines.every((line) => compareQuantities(pendingOf(line), '0') === 0) ? { ...stockTransfer, status: 'RECEIVED', receivedAt: now } : stockTransfer)

  const actions: Record<string, { from: StockTransferStatus; run: (companyId: number, stockTransfer: StockTransfer, body: TransferBody, now: string) => string[] }> = {
    send: {
      from: 'DRAFT',
      run: (companyId, transfer, _body, now) => {
        const errors = transfer.lines.flatMap((line, index) => {
          const available = stock.available(companyId, transfer.fromWarehouseId, line.productId)
          return compareQuantities(line.quantity, available) > 0 ? [`lines[${index}].quantity: transferNotAvailable(available=${available})`]
            : serialsErrors(companyId, line, index, line.quantity, line.serials, (serial, serials) => (serials.isIn(transfer.fromWarehouseId, serial) ? null : 'serialNotAvailable'))
        })
        if (errors.length > 0) return errors
        saveTransfer(companyId, { ...transfer, status: 'IN_TRANSIT', sentAt: now })
        transfer.lines.forEach((line) => {
          stock.move(companyId, transfer.fromWarehouseId, line.productId, `-${line.quantity}`, transfer)
          stock.serials(companyId, line.productId)?.place(line.serials, null)
        })
        return []
      },
    },
    receive: {
      from: 'IN_TRANSIT',
      run: (companyId, transfer, { lines = [] }, now) => {
        const errors = lines.flatMap((arrived, index) => {
          const line = transfer.lines.find((line) => line.productId === arrived.productId)
          if (!line) return [`lines[${index}].productId: transferWithoutProduct`]
          return compareQuantities(arrived.quantity, pendingOf(line)) > 0 ? [`lines[${index}].quantity: transferNotPending(pending=${pendingOf(line)})`]
            : serialsErrors(companyId, line, index, arrived.quantity, arrived.serials ?? [], (serial) => (pendingSerials(line).includes(serial) ? null : 'serialNotInDocument'))
        })
        if (errors.length > 0) return errors
        const arrivedOf = (id: string) => lines.find((line) => line.productId === id)?.quantity ?? '0'
        const serialsOf = (id: string) => lines.find((line) => line.productId === id)?.serials ?? []
        saveTransfer(companyId, finishTransfer({ ...transfer, lines: transfer.lines.map((line) => ({
          ...line, received: addQuantities(line.received, arrivedOf(line.productId)), receivedSerials: [...line.receivedSerials, ...serialsOf(line.productId)],
        })) }, now))
        lines.forEach((line) => {
          stock.move(companyId, transfer.toWarehouseId, line.productId, line.quantity, transfer)
          stock.serials(companyId, line.productId)?.place(line.serials ?? [], transfer.toWarehouseId)
        })
        return []
      },
    },
    close: {
      from: 'IN_TRANSIT',
      run: (companyId, transfer, { reason = '' }, now) => {
        const missing = transfer.lines.map((line) => ({ productId: line.productId, quantity: pendingOf(line), serials: pendingSerials(line) })).filter((line) => compareQuantities(line.quantity, '0') > 0)
        const closed: StockTransfer = { ...transfer, status: 'RECEIVED', closeReason: reason, receivedAt: now }
        saveTransfer(companyId, closed)
        missing.forEach((line) => {
          stock.move(companyId, transfer.fromWarehouseId, line.productId, line.quantity, transfer)
          stock.serials(companyId, line.productId)?.place(line.serials, transfer.fromWarehouseId)
        })
        saveTransfer(companyId, { ...closed, adjustmentNumber: stock.lose(companyId, transfer.fromWarehouseId, missing, reason) })
        return []
      },
    },
    cancel: { from: 'DRAFT', run: (companyId, transfer) => { saveTransfer(companyId, { ...transfer, status: 'CANCELLED' }); return [] } },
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
      if (errors.length > 0) return invalidResponse(errors)
      const rows = transfersOf(companyId).filter((transfer) => !status || transfer.status === status)
      return respondWith(200, true, 'Transfers retrieved', {
        items: rows.slice(page * size, (page + 1) * size).map((row) => ({ ...row, lines: [] })), page, size,
        totalElements: rows.length, totalPages: Math.ceil(rows.length / size),
      })
    }),
    http.get(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const found = transfersOf(companyId).find((transfer) => transfer.id === params.id)
      return found ? respondWith(200, true, 'Transfer retrieved', found) : respondWith(404, false, NOT_FOUND, null)
    }),
    http.post(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key) return invalidResponse(['Idempotency-Key: required'])
      const repeated = transfersOf(companyId).find((transfer) => transfer.id === byKey.get(key))
      if (repeated) return respondWith(201, true, 'Transfer created', repeated)
      const body = await request.json() as TransferDraft
      const errors = draftErrors(companyId, body)
      if (errors.length > 0) return invalidResponse(errors)
      const id = crypto.randomUUID()
      byKey.set(key, id)
      return respondWith(201, true, 'Transfer created', saveTransfer(companyId, {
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
      const current = transfersOf(companyId).find((transfer) => transfer.id === params.id)
      if (!current) return respondWith(404, false, NOT_FOUND, null)
      if (body.version !== current.version) return maskedConflict()
      if (current.status !== 'DRAFT') return invalidResponse(['status: transferNotDraft'])
      const errors = draftErrors(companyId, body)
      if (errors.length > 0) return invalidResponse(errors)
      return respondWith(200, true, 'Transfer updated', saveTransfer(companyId, {
        ...current, fromWarehouseId: body.fromWarehouseId, toWarehouseId: body.toWarehouseId, notes: body.notes ?? null,
        version: current.version + 1, lineCount: body.lines.length, lines: linesOf(companyId, body),
      }))
    }),
    http.post(`${collection}/:id/:action`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key) return invalidResponse(['Idempotency-Key: required'])
      const findTransfer = () => transfersOf(companyId).find((transfer) => transfer.id === params.id)
      const current = findTransfer()
      const action = actions[String(params.action)]
      if (!current || !action) return respondWith(404, false, NOT_FOUND, null)
      if (byKey.has(key)) return respondWith(200, true, 'Transfer', current)
      const body = await request.json() as TransferBody
      if (body.version !== current.version) return maskedConflict()
      if (current.status !== action.from) return invalidResponse([`status: ${action.from === 'DRAFT' ? 'transferNotDraft' : 'transferNotInTransit'}`])
      const errors = action.run(companyId, { ...current, version: current.version + 1 }, body, new Date().toISOString())
      if (errors.length > 0) return invalidResponse(errors)
      byKey.set(key, current.id)
      return respondWith(200, true, 'Transfer', findTransfer())
    }),
  ]
}
