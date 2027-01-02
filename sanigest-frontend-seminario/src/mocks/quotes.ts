import { delay, http } from 'msw'
import { QUOTE_STATUSES, type CreateQuoteRequest, type QuoteDetail, type QuoteStatus, type QuoteSummary } from '@/types/quotes'
import { quoteSchema, toQuoteRequest } from '@/services/quotes/quoteForm'
import { OWN_UNIT_FACTOR, priceOfUnit } from '@/services/products/units'
import { translator } from '@/shared/i18n'
import { EXEMPT } from '@/schemas/invoices'
import type { InvoiceLine, InvoiceLineInput } from '@/types/invoices'
import { apiBaseUrl } from '@/shared/config/env'
import { toApiPath } from '@/errors/fieldPaths'
import { addDays, todayIso } from '@/shared/lib/businessDate'
import { calculateLineAmounts, sumAmounts } from '@/shared/lib/decimal'
import { QUANTITY_MAX_DECIMALS } from '@/shared/lib/quantity'
import { findMockCustomer } from './customers'
import { findMockListPrices, pricedLine } from './priceLists'
import { createMockDraftFromQuote } from './invoices'
import { findMockProduct, findMockUnit } from './products'
import { companyOf, enumParam, normalizeText, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, queryInt, respondWith, splitVersion } from './mockSupport'

/**
 * Simulated quotes: prices of the simulated catalog, expiry calculated on read,
 * version and conversion into a draft of the invoice mock. It is registered with `VITE_MOCK_INVOICES`.
 */

const server = translator('server')

type StoredQuote = Omit<QuoteDetail, 'status'> & { status: Exclude<QuoteStatus, 'EXPIRED'> }
type CompanyStore = { rows: StoredQuote[]; next: number; keys: Map<string, string> }

const store = new Map<number, CompanyStore>()

export const mockQuoteId = (companyId: number, index: number) =>
  `00000000-0000-4000-c100-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`
const sampleId = (group: string, companyId: number, index: number) =>
  `00000000-0000-4000-${group}-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`

export function resetQuotesMock(): void {
  store.clear()
}

/** Lines with the price of the simulated catalog; also those of a recurring invoice. */
export function linesOf(companyId: number, customerId: string, date: string, inputs: readonly InvoiceLineInput[]): InvoiceLine[] {
  const listPrices = findMockListPrices(companyId, { customerId, date, lines: inputs })
  return inputs.map((input) => {
    const product = findMockProduct(companyId, input.productId)
    const list = listPrices.find((price) => price.productId === input.productId)
    const { unit, unitFactor } = findMockUnit(companyId, input.productId, input.unit, 'forSale') ?? { unit: product?.unit, unitFactor: OWN_UNIT_FACTOR }
    const ownPrice = list?.unitPrice ?? product?.price
    const normalPrice = ownPrice && priceOfUnit(ownPrice, unitFactor)
    const { manualPrice, ...line } = { ...pricedLine(input, normalPrice), discountPercent: input.discountPercent ?? '0.00' }
    return {
      ...line, itbisExempt: input.itbisExempt === true, productName: product?.name ?? 'Producto (nombre no disponible)',
      productType: product?.type ?? 'PRODUCT', unit: unit ?? null, unitFactor, lot: null, serials: [],
      priceListId: manualPrice ? null : list?.priceListId ?? null, priceListName: manualPrice ? null : list?.priceListName ?? null,
      originalPrice: manualPrice ? normalPrice ?? null : null, ...calculateLineAmounts(line),
    }
  })
}

function buildRecord(companyId: number, request: CreateQuoteRequest, issueDate: string) {
  const customer = findMockCustomer(companyId, request.customerId)
  const lines = linesOf(companyId, request.customerId, issueDate, request.lines)
  return {
    customerId: request.customerId, customerName: customer?.fullName ?? 'Cliente', customerTaxId: customer?.taxId ?? null,
    issueDate, validUntil: request.validUntil, notes: request.notes ?? null, lines, totals: sumAmounts(lines),
  }
}

function addProblem(current: CompanyStore, companyId: number, request: CreateQuoteRequest, issueDate: string, id: string): StoredQuote {
  const now = new Date().toISOString()
  const created: StoredQuote = {
    id, companyId, number: `COT-${String(current.next).padStart(6, '0')}`, status: 'OPEN', ...buildRecord(companyId, request, issueDate),
    invoice: null, version: 0, createdAt: now, updatedAt: now,
  }
  current.next += 1
  current.rows.unshift(created)
  return created
}

/** COT-000001 expired, COT-000002 rejected and COT-000003 valid. */
function companyStore(companyId: number): CompanyStore {
  let current = store.get(companyId)
  if (!current) {
    current = { rows: [], next: 1, keys: new Map() }
    const today = todayIso()
    const createSample = (index: number, customer: number, product: number, quantity: string, validUntil: string) =>
      addProblem(current as CompanyStore, companyId, {
        customerId: sampleId('9000', companyId, customer), validUntil,
        lines: [{ productId: sampleId('a000', companyId, product), quantity, unitPrice: '0.00', itbisRate: '18.00' }],
      }, addDays(today, -20), mockQuoteId(companyId, index))
    createSample(0, 1, 4, '2', addDays(today, -5))
    createSample(1, 4, 5, '1', addDays(today, 10)).status = 'REJECTED'
    createSample(2, 0, 0, '1', addDays(today, 10))
    store.set(companyId, current)
  }
  return current
}

const statusOf = (quote: StoredQuote): QuoteStatus => (quote.status === 'OPEN' && quote.validUntil < todayIso() ? 'EXPIRED' : quote.status)
const toDetail = (quote: StoredQuote): QuoteDetail => ({ ...quote, status: statusOf(quote) })
const toSummary = (quote: StoredQuote): QuoteSummary => ({
  id: quote.id, number: quote.number, status: statusOf(quote), customerName: quote.customerName, issueDate: quote.issueDate, validUntil: quote.validUntil,
  total: quote.totals.total,
})

export const toFormLines = (lines: readonly InvoiceLineInput[] = []) => lines.map((line) => ({
  productId: line.productId, quantity: line.quantity, unitPrice: line.unitPrice, discountPercent: line.discountPercent ?? '0',
  itbis: line.itbisExempt ? EXEMPT : line.itbisRate, manualPrice: line.manualPrice === true, ...(line.unit && { unit: line.unit }),
}))

/** Shape errors, with the contract's paths, and those of the simulated customer and products. */
export function saleErrors(
  companyId: number, body: { customerId?: string; lines?: readonly InvoiceLineInput[] }, issues: readonly { path: PropertyKey[]; message: string }[],
): string[] {
  const errors = issues.map((issue) => `${toApiPath(issue.path).replace(/\.itbis$/, '.itbisRate')}: ${issue.message}`)
  if (body.customerId && findMockCustomer(companyId, body.customerId)?.status !== 'ACTIVE') errors.push('customerId: El cliente está inactivo')
  body.lines?.forEach((line, index) => {
    const product = findMockProduct(companyId, line.productId)
    if (product && product.status !== 'ACTIVE') errors.push(`lines[${index}].productId: El producto está inactivo`)
    if (!findMockUnit(companyId, line.productId, line.unit, 'forSale')) errors.push(`lines[${index}].unit: ${server('unitNotSold')}`)
  })
  return errors
}

function validateBody(companyId: number, raw: unknown): { errors: string[] } | { request: CreateQuoteRequest } {
  const body = (raw ?? {}) as Partial<CreateQuoteRequest>
  const parsed = quoteSchema(QUANTITY_MAX_DECIMALS).safeParse({
    customerId: body.customerId ?? '', validUntil: body.validUntil ?? '', notes: body.notes ?? '',
    lines: toFormLines(body.lines),
  })
  const errors = saleErrors(companyId, body, parsed.error?.issues ?? [])
  return parsed.success && errors.length === 0 ? { request: toQuoteRequest(parsed.data) } : { errors }
}

const invalidResponse = (errors: readonly string[]) => respondWith(400, false, 'Error de validación', errors.join('; '))

export function createQuotesHandlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  const collection = `${apiBaseUrl}/companies/:companyId/quotes`

  /** Finds the route's quote; `change` modifies it and answers with the result. */
  const onQuote = (change: (found: StoredQuote, body: unknown, companyId: number) => Partial<StoredQuote> | ReturnType<typeof respondWith>) =>
    async ({ params, request }: { params: Record<string, unknown>; request: Request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const body: unknown = request.method === 'GET' ? null : await request.json().catch(() => null)
      const current = companyStore(companyId)
      const found = current.rows.find((row) => row.id === params.id)
      if (!found) return respondWith(404, false, NOT_FOUND, null)
      const result = change(found, body, companyId)
      if (result instanceof Response) return result
      if (Object.keys(result).length > 0) {
        Object.assign(found, result, { version: found.version + 1, updatedAt: new Date().toISOString() })
      }
      return respondWith(200, true, 'Cotización obtenida', toDetail(found))
    }

  return [
    http.get(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const url = new URL(request.url)
      const errors: string[] = []
      const status = enumParam(url, 'status', QUOTE_STATUSES, errors)
      const page = queryInt(url, 'page', 0, 10_000, 0, errors)
      const size = queryInt(url, 'size', 1, 100, 20, errors)
      if (errors.length > 0) return invalidResponse(errors)
      const search = normalizeText((url.searchParams.get('search') ?? '').trim())
      const rows = companyStore(companyId).rows.filter((row) => (!status || statusOf(row) === status)
        && [row.number, row.customerName].some((value) => normalizeText(value).includes(search)))
      return respondWith(200, true, 'Cotizaciones obtenidas', {
        items: rows.slice(page * size, (page + 1) * size).map(toSummary), page, size, totalElements: rows.length,
        totalPages: Math.ceil(rows.length / size),
      })
    }),
    http.post(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const key = request.headers.get('Idempotency-Key')
      if (!key) return invalidResponse(['Idempotency-Key: Es obligatorio'])
      const body: unknown = await request.json().catch(() => null)
      const current = companyStore(companyId)
      const previous = current.rows.find((row) => row.id === current.keys.get(key))
      if (previous) return respondWith(201, true, 'Cotización guardada correctamente', toDetail(previous))
      const result = validateBody(companyId, body)
      if ('errors' in result) return invalidResponse(result.errors)
      const created = addProblem(current, companyId, result.request, todayIso(), crypto.randomUUID())
      current.keys.set(key, created.id)
      return respondWith(201, true, 'Cotización guardada correctamente', toDetail(created))
    }),
    http.get(`${collection}/:id`, onQuote(() => ({}))),
    http.put(`${collection}/:id`, onQuote((found, body, companyId) => {
      const { version, rest, errors } = splitVersion(body)
      const result = validateBody(companyId, rest)
      if ('errors' in result) return invalidResponse([...result.errors, ...errors])
      if (found.status !== 'OPEN' || version !== found.version) return maskedConflict()
      return buildRecord(companyId, result.request, todayIso())
    })),
    http.put(`${collection}/:id/status`, onQuote((found, body) => {
      const { status, version } = body as { status: 'OPEN' | 'REJECTED'; version: number }
      if (version !== found.version || found.status !== (status === 'REJECTED' ? 'OPEN' : 'REJECTED')) return maskedConflict()
      return { status }
    })),
    http.post(`${collection}/:id/invoice`, onQuote((found, body, companyId) => {
      if (found.status === 'INVOICED') return {}
      if ((body as { version: number }).version !== found.version || statusOf(found) !== 'OPEN') return maskedConflict()
      return { status: 'INVOICED', invoice: createMockDraftFromQuote(companyId, toDetail(found)) }
    })),
  ]
}
