import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { AMOUNT_OVER_BALANCE, REFERENCE_REQUIRED } from '@/schemas/sharedLedger'
import { DATE_BEFORE_DOCUMENT } from '@/schemas/payables'
import { apiUrl, server } from '@/test/server'
import { createPayablesHandlers, PAYABLES_SEED, payableIdOf, resetPayablesMock } from './payables'
import { resetSuppliersMock } from './suppliers'

/** Fixed date: the mock dates its data and calculates the aging relative to it. */
const NOW = new Date('2026-12-23T15:00:00Z')
const TODAY = '2026-12-23'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => server.use(...createPayablesHandlers({ latencyMs: 0, now: () => NOW })))
afterEach(() => {
  server.resetHandlers()
  resetPayablesMock()
  resetSuppliersMock()
})
afterAll(() => server.close())

type Json = Record<string, unknown>
type PayableRow = Json & { purchaseId: string; type: string; balance: string; paymentStatus: string; daysOverdue: number; dueDate: string; supplierId: string }
const idOf = (index: number) => payableIdOf(1, index)

async function callEndpoint(method: string, path: string, { body, key }: { body?: unknown; key?: string | null } = {}) {
  const headers: Record<string, string> = { Authorization: 'Bearer t', 'Content-Type': 'application/json' }
  if (method === 'POST' && key !== null) headers['Idempotency-Key'] = key ?? crypto.randomUUID()
  const response = await fetch(apiUrl(`/companies/1${path}`), { method, headers, body: body === undefined ? undefined : JSON.stringify(body) })
  return { status: response.status, ...(await response.json() as { data: unknown; message?: string }) }
}
const listRecords = async (query = '') => (await callEndpoint('GET', `/payables${query}`)).data as { items: PayableRow[]; totalElements: number; summary: Record<string, string> }
const readDetail = async (index: number) => (await callEndpoint('GET', `/payables/${idOf(index)}`)).data as PayableRow & { purchaseVersion: number; documentDate: string; payments: Json[] }
const registerPayment = (index: number, body: Json, key?: string) => callEndpoint('POST', `/purchases/${idOf(index)}/payments`, { body, key })
const createValidValues = (purchaseVersion: number, changes: Json = {}) => ({ amount: '100.00', paymentDate: TODAY, method: 'CASH', account: '00000000-0000-4000-ac00-000100000000', purchaseVersion, ...changes })

describe('payables mock', () => {
  it('15 accounts of the three types: coming due, in each bucket, 3 partial and 2 paid; repeated suppliers', async () => {
    const all = await listRecords('?includePaid=true&size=100')
    expect(all.totalElements).toBe(PAYABLES_SEED)
    const countMatching = (field: (row: PayableRow) => boolean) => all.items.filter(field).length
    expect(countMatching((row) => row.paymentStatus === 'PARTIAL')).toBe(3)
    expect(countMatching((row) => row.paymentStatus === 'PAID')).toBe(2)
    expect(new Set(all.items.map((row) => row.type))).toEqual(new Set(['PURCHASE', 'EXPENSE', 'ASSET']))
    expect(new Set(all.items.map((row) => row.supplierId)).size).toBeLessThan(PAYABLES_SEED)
    for (const aging of ['CURRENT', 'D1_30', 'D31_60', 'D61_90', 'D90_PLUS']) {
      expect((await listRecords(`?aging=${aging}`)).totalElements).toBeGreaterThan(0)
    }
  })

  it('excludes paid ones by default; summary over the filter with daysOverdue from the injected "today"', async () => {
    const open = await listRecords()
    expect(open.totalElements).toBe(13)
    const oldest = open.items.find((row) => row.purchaseId === idOf(10)) as PayableRow
    expect(oldest.daysOverdue).toBe(130)
    expect(oldest.dueDate).toBe('2026-08-15')
    expect(open.summary.d90Plus).not.toBe('0.00')
    expect(Object.keys(open.summary).sort()).toEqual(['current', 'd1_30', 'd31_60', 'd61_90', 'd90Plus', 'outstanding', 'overdue', 'paidInRange'])
  })

  it('search by concept, supplier invoice and supplier; filter by type', async () => {
    expect((await listRecords('?search=toner')).items.map((row) => row.purchaseId)).toEqual([idOf(9)])
    expect((await listRecords('?search=F-10234')).items.map((row) => row.purchaseId)).toEqual([idOf(0)])
    expect((await listRecords('?search=oficentro')).totalElements).toBe(3)
    expect((await listRecords('?type=ASSET')).items.every((row) => row.type === 'ASSET')).toBe(true)
  })

  it('cash ones and drafts are not payables: 404', async () => {
    expect((await callEndpoint('GET', `/payables/${idOf(15)}`)).status).toBe(404)
    expect((await callEndpoint('GET', `/payables/${idOf(16)}`)).status).toBe(404)
    expect((await registerPayment(15, createValidValues(1))).status).toBe(404)
  })

  it('a payment lowers the balance, moves to PARTIAL and then to PAID, and raises the version', async () => {
    const before = await readDetail(0)
    const first = await registerPayment(0, createValidValues(before.purchaseVersion, { amount: '450.00' }))
    expect(first.status).toBe(201)
    expect(first.data).toMatchObject({ balance: '21000.00', paymentStatus: 'PARTIAL', purchaseVersion: before.purchaseVersion + 1, payment: { number: 'PAG-000007' } })
    const rest = await registerPayment(0, createValidValues(before.purchaseVersion + 1, { amount: '21000.00' }))
    expect(rest.data).toMatchObject({ balance: '0.00', paymentStatus: 'PAID' })
  })

  it('409 if it is paid or the version is not the current one', async () => {
    const paid = await readDetail(13)
    expect((await registerPayment(13, createValidValues(paid.purchaseVersion))).status).toBe(409)
    expect((await registerPayment(0, createValidValues(99))).status).toBe(409)
  })

  it('400: amount greater than the balance, reference with transfer, date before the document, extra fields', async () => {
    const day = await readDetail(0)
    const messageOf = async (changes: Json) => String((await registerPayment(0, createValidValues(day.purchaseVersion, changes))).data)
    expect(await messageOf({ amount: '21450.01' })).toContain(AMOUNT_OVER_BALANCE)
    expect(await messageOf({ method: 'TRANSFER' })).toContain(REFERENCE_REQUIRED)
    expect(await messageOf({ paymentDate: '2026-01-01' })).toContain(DATE_BEFORE_DOCUMENT)
    expect(await messageOf({ invoiceVersion: 1 })).toContain('campo no permitido')
    expect((await registerPayment(0, createValidValues(day.purchaseVersion), undefined)).status).toBe(201)
  })

  it('idempotency: the same key returns the first result without duplicating', async () => {
    const day = await readDetail(0)
    const key = crypto.randomUUID()
    const response = await registerPayment(0, createValidValues(day.purchaseVersion), key)
    const repeated = await registerPayment(0, createValidValues(day.purchaseVersion), key)
    expect(repeated.data).toEqual(response.data)
    expect((await readDetail(0)).payments).toHaveLength(1)
    expect((await callEndpoint('POST', `/purchases/${idOf(0)}/payments`, { body: createValidValues(day.purchaseVersion), key: null })).status).toBe(400)
  })
})
