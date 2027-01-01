import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { agingOf, daysOverdue, isOverdue } from '@/services/receivables/aging'
import { AMOUNT_OVER_BALANCE, REFERENCE_REQUIRED } from '@/schemas/receivables'
import { apiUrl, server } from '@/test/server'
import { resetCustomersMock } from './customers'
import { createReceivablesHandlers, RECEIVABLES_SEED, resetReceivablesMock } from './receivables'

/** Fixed date: the mock dates its data and calculates the aging relative to it. */
const NOW = new Date('2026-12-23T15:00:00Z')
const TODAY = '2026-12-23'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => server.use(...createReceivablesHandlers({ latencyMs: 0, now: () => NOW })))
afterEach(() => {
  server.resetHandlers()
  resetReceivablesMock()
  resetCustomersMock()
})
afterAll(() => server.close())

type Json = Record<string, unknown>
type ReceivableRow = Json & { invoiceId: string; balance: string; paymentStatus: string; daysOverdue: number; dueDate: string; customerId: string }
const SARAI = '00000000-0000-4000-9000-000100000000'
const idOf = (index: number) => `00000000-0000-4000-d000-0001${String(index).padStart(8, '0')}`

async function callEndpoint(method: string, path: string, { body, key }: { body?: unknown; key?: string | null } = {}) {
  const headers: Record<string, string> = { Authorization: 'Bearer t', 'Content-Type': 'application/json' }
  if (method === 'POST' && key !== null) headers['Idempotency-Key'] = key ?? crypto.randomUUID()
  const response = await fetch(apiUrl(`/companies/1${path}`), { method, headers, body: body === undefined ? undefined : JSON.stringify(body) })
  return { status: response.status, ...(await response.json() as { data: unknown }) }
}
const listRecords = async (query = '') => (await callEndpoint('GET', `/receivables${query}`)).data as { items: ReceivableRow[]; totalElements: number; summary: Record<string, string> }
const readDetail = async (index: number) => (await callEndpoint('GET', `/receivables/${idOf(index)}`)).data as ReceivableRow & { invoiceVersion: number; payments: Json[] }
const registerPayment = (index: number, body: Json, key?: string) => callEndpoint('POST', `/invoices/${idOf(index)}/payments`, { body: { account: ACCOUNT, ...body }, key })
const ACCOUNT = '00000000-0000-4000-ac00-000100000000'

describe('receivables mock', () => {
  it('15 accounts: coming due, overdue in each bucket, 3 partial and 2 paid; repeated customers', async () => {
    const all = await listRecords('?includePaid=true&size=100')
    expect(all.totalElements).toBe(RECEIVABLES_SEED)
    const byStatus = (text: string) => all.items.filter((receivable) => receivable.paymentStatus === text).length
    expect(byStatus('PARTIAL')).toBe(3)
    expect(byStatus('PAID')).toBe(2)
    for (const aging of ['CURRENT', 'D1_30', 'D31_60', 'D61_90', 'D90_PLUS']) {
      expect((await listRecords(`?aging=${aging}`)).totalElements, aging).toBeGreaterThanOrEqual(2)
    }
    expect(all.items.filter((receivable) => receivable.customerId === SARAI).length).toBeGreaterThan(1)
    // By due date ascending.
    const dates = all.items.map((receivable) => receivable.dueDate)
    expect(dates).toEqual([...dates].sort())
  })

  it('excludes paid ones by default; OVERDUE is balance > 0 and due date before today', async () => {
    expect((await listRecords()).totalElements).toBe(13)
    expect((await listRecords('?status=PAID')).totalElements).toBe(2)
    const overdue = await listRecords('?status=OVERDUE')
    expect(overdue.items.every((receivable) => receivable.daysOverdue > 0 && receivable.dueDate < TODAY)).toBe(true)
    // The one due today is up to date.
    const dueToday = (await listRecords('?size=100')).items.find((receivable) => receivable.dueDate === TODAY)
    expect(dueToday?.daysOverdue).toBe(0)
  })

  it('summary: over the whole filter and balanced (outstanding = buckets, overdue = outstanding − current)', async () => {
    const whole = (await listRecords('?size=100')).summary
    expect((await listRecords('?size=2')).summary).toEqual(whole)
    const centsOf = (value: string) => Math.round(Number(value) * 100)
    expect(centsOf(whole.outstanding)).toBe(['current', 'd1_30', 'd31_60', 'd61_90', 'd90Plus'].reduce((total, key) => total + centsOf(whole[key]), 0))
    expect(centsOf(whole.overdue)).toBe(centsOf(whole.outstanding) - centsOf(whole.current))
  })

  it('filters: customer, search and due date range; invalid parameters → 400', async () => {
    expect((await listRecords(`?customerId=${SARAI}`)).items.every((receivable) => receivable.customerId === SARAI)).toBe(true)
    expect((await listRecords('?search=fac-900004')).items.map((receivable) => receivable.invoiceNumber)).toEqual(['FAC-900004'])
    expect((await listRecords(`?from=${TODAY}&to=${TODAY}`)).items.map((receivable) => receivable.dueDate)).toEqual([TODAY])
    expect((await callEndpoint('GET', '/receivables?status=X')).status).toBe(400)
    expect((await callEndpoint('GET', '/receivables?from=2026-12-02&to=2026-12-01')).status).toBe(400)
  })

  it('a collection lowers the balance and moves to PARTIAL and then to PAID', async () => {
    const before = await readDetail(0)
    expect(before.paymentStatus).toBe('PENDING')
    const first = await registerPayment(0, { amount: '500.25', paymentDate: TODAY, method: 'CASH', invoiceVersion: before.invoiceVersion })
    expect(first.status).toBe(201)
    expect(first.data).toMatchObject({ balance: '17999.75', paymentStatus: 'PARTIAL', payment: { number: 'REC-000007', amount: '500.25' } })
    const middle = await readDetail(0)
    const second = await registerPayment(0, { amount: middle.balance, paymentDate: TODAY, method: 'CARD', invoiceVersion: middle.invoiceVersion })
    expect(second.data).toMatchObject({ balance: '0.00', paymentStatus: 'PAID' })
    expect((await readDetail(0)).payments).toHaveLength(2)
  })

  it('validations: amount > balance, reference, dates and disallowed fields', async () => {
    const receivable = await readDetail(0)
    const base = { paymentDate: TODAY, method: 'CASH', invoiceVersion: receivable.invoiceVersion }
    const errorOf = async (body: Json) => {
      const response = await registerPayment(0, body)
      expect(response.status).toBe(400)
      return response.data as string
    }
    expect(await errorOf({ ...base, amount: '18500.01' })).toBe(`amount: ${AMOUNT_OVER_BALANCE}`)
    expect(await errorOf({ ...base, amount: '0.00' })).toMatch(/^amount: /)
    expect(await errorOf({ ...base, amount: '1.00', method: 'TRANSFER' })).toBe(`reference: ${REFERENCE_REQUIRED}`)
    expect(await errorOf({ ...base, amount: '1.00', paymentDate: '2026-12-24' })).toMatch(/^paymentDate: /)
    expect(await errorOf({ ...base, amount: '1.00', paymentDate: '2026-01-01' })).toMatch(/^paymentDate: /)
    expect(await errorOf({ ...base, amount: '1.00', extra: 1 })).toMatch(/^extra: /)
    expect(await errorOf({ ...base, amount: '1.00', account: undefined })).toBe('account: Es obligatorio')
    expect(await errorOf({ ...base, amount: '1.00', account: 'x' })).toBe('account: Debe ser un UUID')
  })

  it('masked 409 if the invoice is already paid or its version changed', async () => {
    const paid = await readDetail(13)
    expect(paid.paymentStatus).toBe('PAID')
    expect((await registerPayment(13, { amount: '1.00', paymentDate: TODAY, method: 'CASH', invoiceVersion: paid.invoiceVersion })).status).toBe(409)
    const receivable = await readDetail(1)
    expect((await registerPayment(1, { amount: '1.00', paymentDate: TODAY, method: 'CASH', invoiceVersion: receivable.invoiceVersion + 1 })).status).toBe(409)
  })

  it('idempotency: the same key returns the first collection without registering another; without a key → 400', async () => {
    const receivable = await readDetail(1)
    const key = crypto.randomUUID()
    const body = { amount: '100.00', paymentDate: TODAY, method: 'CASH', invoiceVersion: receivable.invoiceVersion }
    const response = await registerPayment(1, body, key)
    const repeated = await registerPayment(1, body, key)
    expect(repeated.status).toBe(201)
    expect(repeated.data).toEqual(response.data)
    expect((await readDetail(1)).payments).toHaveLength(1)
    expect((await callEndpoint('POST', `/invoices/${idOf(1)}/payments`, { body, key: null })).status).toBe(400)
  })
})

/** The server calculates the aging; the mock replicates it with this logic (the screen does not use it). */
describe('aging and overdue', () => {
  it.each([
    { label: 'due today', due: '2026-12-23', days: 0, bucket: 'CURRENT', overdue: false },
    { label: 'due tomorrow', due: '2026-12-24', days: 0, bucket: 'CURRENT', overdue: false },
    { label: 'due yesterday', due: '2026-12-22', days: 1, bucket: 'D1_30', overdue: true },
    { label: '30 days late', due: '2026-11-23', days: 30, bucket: 'D1_30', overdue: true },
    { label: '31 days late', due: '2026-11-22', days: 31, bucket: 'D31_60', overdue: true },
    { label: '60 days late', due: '2026-10-24', days: 60, bucket: 'D31_60', overdue: true },
    { label: '61 days late', due: '2026-10-23', days: 61, bucket: 'D61_90', overdue: true },
    { label: '90 days late', due: '2026-09-24', days: 90, bucket: 'D61_90', overdue: true },
    { label: '91 days late', due: '2026-09-23', days: 91, bucket: 'D90_PLUS', overdue: true },
  ])('$label → $days days, $bucket', ({ due, days, bucket, overdue }) => {
    expect(daysOverdue(due, '100.00', TODAY)).toBe(days)
    expect(agingOf(due, '100.00', TODAY)).toBe(bucket)
    expect(isOverdue(due, '100.00', TODAY)).toBe(overdue)
  })

  it("crosses years and months without depending on the browser's time zone", () => {
    expect(daysOverdue('2026-12-31', '1.00', '2027-01-01')).toBe(1)
    expect(daysOverdue('2026-02-28', '1.00', '2026-03-01')).toBe(1)
  })

  it('without a balance there is no delay or bucket', () => {
    expect(daysOverdue('2026-01-01', '0.00', TODAY)).toBe(0)
    expect(agingOf('2026-01-01', '0.00', TODAY)).toBeNull()
    expect(isOverdue('2026-01-01', '0.00', TODAY)).toBe(false)
  })
})
