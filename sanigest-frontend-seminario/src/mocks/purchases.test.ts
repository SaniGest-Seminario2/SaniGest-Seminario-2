import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { server, apiUrl } from '@/test/server'
import { createPurchasesHandlers, PURCHASES_SEED, resetPurchasesMock } from './purchases'
import { resetProductsMock } from './products'
import { resetSuppliersMock } from './suppliers'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => server.use(...createPurchasesHandlers({ latencyMs: 0 })))
afterEach(() => {
  server.resetHandlers()
  resetPurchasesMock()
  resetSuppliersMock()
  resetProductsMock()
})
afterAll(() => server.close())

type Json = Record<string, unknown>
const SUPPLIER = '00000000-0000-4000-8000-000100000000'
const PAPER = '00000000-0000-4000-a000-000100000003'
const SERVICE = '00000000-0000-4000-a000-000100000000'

async function call(method: string, path: string, { body, key }: { body?: unknown; key?: string | null } = {}) {
  const headers: Record<string, string> = { Authorization: 'Bearer t', 'Content-Type': 'application/json' }
  if (method === 'POST' && key !== null) headers['Idempotency-Key'] = key ?? crypto.randomUUID()
  const response = await fetch(apiUrl(`/companies/1/purchases${path}`), { method, headers, body: body === undefined ? undefined : JSON.stringify(body) })
  return { status: response.status, ...(await response.json() as { data: unknown }) }
}
const list = async (query = '') => (await call('GET', query)).data as { items: Json[]; totalElements: number; summary: Json }

const purchase = (changes: Json = {}): Json => ({
  type: 'PURCHASE', supplierId: SUPPLIER, documentDate: '2026-12-10', receiptType: 'CREDITO_FISCAL', ncf: 'B0100000001', paymentCondition: 'CASH',
  status: 'REGISTERED', receptionStatus: 'PENDING',
  lines: [{ productId: PAPER, quantity: '10', unitCost: '250.00', discountPercent: '0.00', itbisRate: '18.00' }],
  ...(changes.paymentCondition === 'CREDIT' ? {} : { paymentMethod: 'CASH', paymentAccount: '00000000-0000-4000-ac00-000100000000' }),
  ...changes,
})

describe('purchases and expenses mock', () => {
  it('12 sample records with names from the other mocks; drafts do not count in the summary', async () => {
    const all = await list('?size=100')
    expect(all.totalElements).toBe(PURCHASES_SEED)
    expect(new Set(all.items.map((i) => i.type))).toEqual(new Set(['PURCHASE', 'EXPENSE', 'ASSET']))
    expect(all.items.filter((i) => i.status === 'DRAFT')).toHaveLength(2)
    expect(all.items.some((i) => i.paymentStatus === 'PARTIAL')).toBe(true)
    expect(all.items.map((i) => i.supplierName)).toContain('OfiCentro Dominicana')
    expect(all.items.map((i) => i.concept)).toContain('Papel bond A4')
    // Sorted by date descending.
    const dates = all.items.map((i) => i.documentDate as string)
    expect(dates).toEqual([...dates].sort().reverse())
    const drafts = await list('?status=DRAFT')
    expect(drafts.summary.total).toBe('0.00')
  })

  it('the summary covers the whole filter, not just the page', async () => {
    const whole = await list('?size=100')
    const paged = await list('?size=2')
    expect(paged.items).toHaveLength(2)
    expect(paged.summary).toEqual(whole.summary)
    const s = whole.summary as Record<string, string>
    const sum = (...v: string[]) => v.reduce((a, b) => a + Math.round(Number(b) * 100), 0)
    expect(sum(s.purchases, s.expenses, s.assets)).toBe(sum(s.total))
    expect(sum(s.paid, s.outstanding)).toBe(sum(s.total))
  })

  it('filters: type, payment status, search and date range (invalid → 400)', async () => {
    expect((await list('?type=EXPENSE')).items.every((i) => i.type === 'EXPENSE')).toBe(true)
    expect((await list('?status=PENDING')).items.every((i) => i.paymentStatus === 'PENDING' && i.status === 'REGISTERED')).toBe(true)
    expect((await list('?search=electricidad')).items.map((i) => i.concept)).toEqual(['Factura de electricidad de noviembre'])
    const ranged = await list('?from=2026-11-10&to=2026-11-20')
    expect(ranged.items.every((i) => (i.documentDate as string) >= '2026-11-10' && (i.documentDate as string) <= '2026-11-20')).toBe(true)
    const bad = await call('GET', '?from=2026-12-02&to=2026-12-01')
    expect(bad.status).toBe(400)
    expect(bad.data).toBe('from: Debe ser anterior o igual a to')
  })

  it('creation: cash starts paid and credit pending with balance = total; draft without payment status', async () => {
    const cash = (await call('POST', '', { body: purchase() })).data as Json
    expect(cash).toMatchObject({ number: 'CMP-000013', status: 'REGISTERED', paymentStatus: 'PAID', balance: '0.00', total: '2950.00' })
    expect((cash.lines as Json[])[0]).toMatchObject({ productName: 'Papel bond A4', itbis: '450.00' })
    const credit = (await call('POST', '', { body: purchase({ paymentCondition: 'CREDIT', dueDate: '2027-01-09' }) })).data as Json
    expect(credit).toMatchObject({ paymentStatus: 'PENDING', balance: '2950.00' })
    const draft = (await call('POST', '', { body: purchase({ status: 'DRAFT' }) })).data as Json
    expect(draft).toMatchObject({ status: 'DRAFT', paymentStatus: null, balance: '0.00' })
  })

  it('400 with the "field: message" format and line paths', async () => {
    const response = await call('POST', '', {
      body: purchase({
        paymentCondition: 'CREDIT', ncf: 'B01', expense: {},
        lines: [{ productId: SERVICE, quantity: '0', unitCost: '1', discountPercent: '0.00', itbisRate: '18.00', extra: 'x' }],
      }),
    })
    expect(response.status).toBe(400)
    const detail = response.data as string
    expect(detail).toContain('expense: campo no permitido')
    expect(detail).toContain('lines[0].extra: campo no permitido')
    expect(detail).toContain('lines[0].quantity: Debe ser una cantidad mayor que 0')
    expect(detail).toContain('lines[0].unitCost: Debe ser un monto válido')
    expect(detail).toContain('lines[0].productId: Debe ser un producto activo del catálogo')
    expect(detail).toContain('dueDate: Es obligatorio con pago a crédito')
    expect(detail).toContain('ncf: Debe ser un NCF')
  })

  it('Idempotency-Key: required; when repeated it returns the same record without creating another', async () => {
    expect((await call('POST', '', { body: purchase(), key: null })).status).toBe(400)
    const key = crypto.randomUUID()
    const [first, second] = await Promise.all([call('POST', '', { body: purchase(), key }), call('POST', '', { body: purchase(), key })])
    expect((first.data as Json).id).toBe((second.data as Json).id)
    expect((await list('?size=100')).totalElements).toBe(PURCHASES_SEED + 1)
  })

  it('receptions: adds what was received, does not duplicate with the same key and does not exceed what is pending', async () => {
    const created = (await call('POST', '', { body: purchase() })).data as Json
    const path = `/${String(created.id)}/receptions`
    const body = (quantity: string, purchaseVersion: number, changes: Json = {}) =>
      ({ receptionDate: '2026-12-10', notes: null, purchaseVersion, lines: [{ productId: PAPER, quantity }], ...changes })
    expect((await call('GET', path)).data).toMatchObject({ receptionStatus: 'PENDING', products: [{ ordered: '10', received: '0', pending: '10' }] })
    const key = crypto.randomUUID()
    const first = await call('POST', path, { body: body('4', 0), key })
    expect(first).toMatchObject({ status: 201, data: { reception: { number: 'RCP-000001' }, purchase: { receptionStatus: 'PARTIAL', purchaseVersion: 1 } } })
    expect((await call('POST', path, { body: body('4', 0), key })).data).toEqual(first.data)
    expect((await call('POST', path, { body: body('1', 0) })).status).toBe(409)
    expect((await call('POST', path, { body: body('7', 1) })).data).toBe('lines[0].quantity: Supera lo pendiente: 6')
    expect((await call('POST', path, { body: body('1', 1, { receptionDate: '2999-01-01' }) })).data).toBe('receptionDate: No puede ser posterior a hoy')
    expect((await call('POST', path, { body: body('1', 1, { lines: [{ productId: SERVICE, quantity: '1' }] }) })).data)
      .toBe('lines[0].productId: El producto no está en la compra')
    expect((await call('POST', path, { body: body('6', 1) })).data).toMatchObject({ purchase: { receptionStatus: 'COMPLETE', products: [{ pending: '0' }] } })
    expect((await call('POST', path, { body: body('1', 2) })).status).toBe(409)
  })

  it('registering requires NCF, cost and a date not in the future; a draft does not', async () => {
    const incomplete = { ncf: undefined, documentDate: '2999-01-01', lines: [{ productId: PAPER, quantity: '1', unitCost: '0.00', discountPercent: '0.00', itbisRate: '18.00' }] }
    const rejected = await call('POST', '', { body: purchase(incomplete) })
    expect(rejected.status).toBe(400)
    for (const path of ['documentDate: ', 'ncf: ', 'lines[0].unitCost: ']) expect(rejected.data).toContain(path)
    expect((await call('POST', '', { body: purchase({ ...incomplete, status: 'DRAFT' }) })).status).toBe(201)
    expect((await call('POST', '', { body: purchase({ receptionStatus: 'PARTIAL' }) })).status).toBe(400)
  })

  it('PUT: 409 by version and for editing a registered record; a draft can be registered', async () => {
    const all = await list('?size=100')
    const draftId = all.items.find((i) => i.status === 'DRAFT' && i.type === 'PURCHASE')?.id as string
    const registeredId = all.items.find((i) => i.status === 'REGISTERED')?.id as string
    const body = purchase({ status: 'DRAFT' })
    expect((await call('PUT', `/${draftId}`, { body: { ...body, version: 5 } })).status).toBe(409)
    expect((await call('PUT', `/${draftId}`, { body })).status).toBe(400)
    const registered = await call('PUT', `/${draftId}`, { body: { ...body, status: 'REGISTERED', version: 0 } })
    expect(registered.status).toBe(200)
    expect(registered.data).toMatchObject({ status: 'REGISTERED', version: 1 })
    expect((await call('PUT', `/${draftId}`, { body: { ...body, version: 1 } })).status).toBe(409)
    expect((await call('PUT', `/${registeredId}`, { body: { ...body, version: 0 } })).status).toBe(409)
    expect((await call('PUT', '/no-existe', { body: { ...body, version: 0 } })).status).toBe(404)
  })
})
