import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { EXCESS_OVER_CASH } from '@/features/cash/model/cashMath'
import { apiUrl, server } from '@/test/server'
import { createCashHandlers, NO_OPEN_SESSION, OTHER_CASHIER, OTHER_CASHIER_ID, resetCashMock, SESSION_NOT_FOUND } from './cash'
import { resetCustomersMock } from './customers'
import { createReceivablesHandlers, resetReceivablesMock } from './receivables'

/** Fixed time: the mock dates its data and its shifts relative to it. */
const NOW = new Date('2026-12-23T12:03:00Z')

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => server.use(...createCashHandlers({ latencyMs: 0, now: () => NOW }), ...createReceivablesHandlers({ latencyMs: 0, now: () => NOW })))
afterEach(() => {
  server.resetHandlers()
  resetCashMock()
  resetReceivablesMock()
  resetCustomersMock()
})
afterAll(() => server.close())

type Json = Record<string, unknown>
const ACCOUNT = '00000000-0000-4000-ac00-000100000000'
/** Invoices of the accounts receivable mock: 1 = FAC-900002 (RD$ 4,130.00) and 11 = FAC-900012 (RD$ 2,950.00). */
const invoiceId = (i: number) => `00000000-0000-4000-d000-0001${String(i).padStart(8, '0')}`

async function call(method: string, path: string, { body, key, token = 't' }: { body?: unknown; key?: string; token?: string } = {}) {
  const headers: Record<string, string> = { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' }
  if (method === 'POST') headers['Idempotency-Key'] = key ?? crypto.randomUUID()
  const response = await fetch(apiUrl(`/companies/1${path}`), { method, headers, body: body === undefined ? undefined : JSON.stringify(body) })
  const json = await response.json() as { data: unknown; message: string }
  return { status: response.status, message: json.message, data: json.data as Json & { [k: string]: unknown } }
}
const open = (openingFloat = '2000.00', opts = {}) => call('POST', '/cash-sessions', { body: { openingFloat, durationHours: 8 }, ...opts })
const invoice = async (i: number) => (await call('GET', `/receivables/${invoiceId(i)}`)).data as Json & { balance: string; invoiceVersion: number }

async function collect(sessionId: string, i: number, tenders: Json[], extra: Json = {}, key?: string) {
  const withAccount = tenders.map((t) => ({ account: ACCOUNT, ...t }))
  const inv = await invoice(i)
  const current = (await call("GET", `/cash-sessions/${sessionId}`)).data as { version: number }
  return call('POST', `/cash-sessions/${sessionId}/collections`, {
    body: { invoiceId: invoiceId(i), invoiceVersion: inv.invoiceVersion, tenders: withAccount, sessionVersion: current.version, ...extra }, key,
  })
}

describe('cash register mock without CASH_SESSIONS_READ', () => {
  beforeEach(() => server.use(...createCashHandlers({ latencyMs: 0, now: () => NOW, readAll: false })))

  it("only own shifts, cashierId is ignored and someone else's is a 404 like a missing one", async () => {
    const own = (await call('GET', '/cash-sessions')).data as { items: Json[] }
    expect(own.items.map((s) => s.number)).toEqual(['CAJ-000001'])
    const ignored = (await call('GET', `/cash-sessions?cashierId=${OTHER_CASHIER_ID}`)).data as { items: Json[] }
    expect(ignored.items.map((s) => s.number)).toEqual(['CAJ-000001'])
    const mine = await call('GET', `/cash-sessions/${own.items[0].id as string}`)
    expect(mine.status).toBe(200)
    // Someone else's is searched with another user, who does see it in their own list.
    const other = (await call('GET', '/cash-sessions', { token: 'otro' })).data as { items: Json[] }
    const foreign = await call('GET', `/cash-sessions/${other.items[0].id as string}`)
    expect(foreign).toMatchObject({ status: 404, message: SESSION_NOT_FOUND })
    expect((await call('GET', `/cash-sessions/${crypto.randomUUID()}`)).status).toBe(404)
  })
})

describe('cash register mock', () => {
  it('a previously closed shift with a negative difference and another from another cashier; without an open shift, 404', async () => {
    expect(await call('GET', '/cash-sessions/current')).toMatchObject({ status: 404, message: NO_OPEN_SESSION })
    const history = (await call('GET', '/cash-sessions?status=CLOSED')).data as { items: Json[] }
    expect(history.items.map((s) => [s.number, s.openedBy, s.difference])).toEqual([
      ['CAJ-000001', 'Usuario de prueba', '-150.00'], ['CAJ-000002', OTHER_CASHIER, '0.00'],
    ])
    const filtered = (await call('GET', `/cash-sessions?cashierId=${OTHER_CASHIER_ID}`)).data as { items: Json[] }
    expect(filtered.items.map((s) => s.number)).toEqual(['CAJ-000002'])
  })

  it('one open shift per user: the second is a 409; another user opens their own', async () => {
    const first = await open()
    expect(first.status).toBe(201)
    expect(first.data).toMatchObject({ number: 'CAJ-000003', status: 'OPEN', openingFloat: '2000.00', openedAt: NOW.toISOString() })
    expect((await open()).status).toBe(409)
    expect((await open('0.00', { token: 'otro' })).status).toBe(201)
    expect((await open('-1')).status).toBe(400)
  })

  it('idempotency: the same key returns the same shift and the same collection', async () => {
    const key = crypto.randomUUID()
    const a = await open('100.00', { key })
    const b = await open('100.00', { key })
    expect(b.status).toBe(201)
    expect(b.data.id).toBe(a.data.id)
    const id = a.data.id as string
    const ckey = crypto.randomUUID()
    const c1 = await collect(id, 1, [{ method: 'CASH', amount: '100.00' }], {}, ckey)
    expect(c1.status).toBe(201)
    const c2 = await call('POST', `/cash-sessions/${id}/collections`, { body: {}, key: ckey })
    expect((c2.data.collection as Json).id).toBe((c1.data.collection as Json).id)
    expect((await invoice(1)).balance).toBe('4030.00')
    expect(((await call('GET', `/receivables/${invoiceId(1)}`)).data as { payments: Json[] }).payments).toHaveLength(1)
  })

  it('collection with several payment methods and change: applied, balance, totals and shift version', async () => {
    const id = (await open('2000.00')).data.id as string
    // FAC-900012: RD$ 2,950.00.
    const r = await collect(id, 11, [{ method: 'CARD', amount: '2000.00' }, { method: 'CASH', amount: '1000.00' }], { notes: 'ok' })
    expect(r.status).toBe(201)
    expect(r.data.collection).toMatchObject({ received: '3000.00', applied: '2950.00', change: '50.00', number: 'RCJ-000002' })
    expect(r.data.invoice).toMatchObject({ balance: '0.00', paymentStatus: 'PAID' })
    expect(r.data.session).toMatchObject({
      version: 1, totals: { collected: '2950.00', cash: '1000.00', cashChange: '50.00', netCash: '950.00', otherMethods: '2000.00', expectedCash: '2950.00', count: 1, cashSales: '0.00', cashRefunds: '0.00' },
    })
    // One real invoice payment per payment method, with the change deducted from the cash.
    const payments = ((await call('GET', `/receivables/${invoiceId(11)}`)).data as { payments: Json[] }).payments
    expect(payments.map((p) => [p.method, p.amount])).toEqual([['CARD', '2000.00'], ['CASH', '950.00']])
  })

  it('the change is deducted from the last cash payment, like CashPolicy.split', async () => {
    const id = (await open('0.00')).data.id as string
    // FAC-900012: RD$ 2,950.00. Cash 2,000 + card 500 + cash 600: change 150, from the last cash.
    const r = await collect(id, 11, [{ method: 'CASH', amount: '2000.00' }, { method: 'CARD', amount: '500.00' }, { method: 'CASH', amount: '600.00' }])
    expect(r.data.collection).toMatchObject({ received: '3100.00', applied: '2950.00', change: '150.00' })
    const payments = ((await call('GET', `/receivables/${invoiceId(11)}`)).data as { payments: Json[] }).payments
    expect(payments.map((p) => [p.method, p.amount])).toEqual([['CASH', '2000.00'], ['CARD', '500.00'], ['CASH', '450.00']])
    const tenders = (r.data.collection as { tenders: Json[] }).tenders
    expect(tenders.map((t) => t.paymentId)).toEqual(payments.map((p) => p.id))
    expect(tenders.every((t) => t.reference === null)).toBe(true)
  })

  it('unknown properties: 400, also inside the payment methods', async () => {
    expect((await call('POST', '/cash-sessions', { body: { openingFloat: '1.00', durationHours: 8, extra: 1 } })).status).toBe(400)
    const id = (await open()).data.id as string
    const r = await collect(id, 11, [{ method: 'CASH', amount: '1.00', notes: 'x' }])
    expect(r.status).toBe(400)
    expect(JSON.stringify(r)).toContain('tenders[0].notes')
  })

  it('rules: excess without cash, reference, 1–5 payment methods', async () => {
    const id = (await open()).data.id as string
    const excess = await collect(id, 11, [{ method: 'CARD', amount: '3000.00' }])
    expect(excess.status).toBe(400)
    expect(JSON.stringify(excess)).toContain(`tenders: ${EXCESS_OVER_CASH}`)
    const ref = await collect(id, 11, [{ method: 'TRANSFER', amount: '10.00' }])
    expect(JSON.stringify(ref)).toContain('tenders[0].reference')
    expect(JSON.stringify(await collect(id, 11, [{ method: 'CASH', amount: '1.00', account: undefined }]))).toContain('tenders[0].account')
    expect((await collect(id, 11, [])).status).toBe(400)
    expect((await collect(id, 11, Array.from({ length: 6 }, () => ({ method: 'CASH', amount: '1.00' })))).status).toBe(400)
  })

  it('409: paid invoice, old invoice or shift version and closed shift', async () => {
    const id = (await open()).data.id as string
    expect((await collect(id, 11, [{ method: 'CASH', amount: '2950.00' }])).status).toBe(201)
    expect((await collect(id, 11, [{ method: 'CASH', amount: '1.00' }])).status).toBe(409)
    expect((await collect(id, 1, [{ method: 'CASH', amount: '1.00' }], { invoiceVersion: 0 })).status).toBe(409)
    expect((await collect(id, 1, [{ method: 'CASH', amount: '1.00' }], { sessionVersion: 0 })).status).toBe(409)
    const current = (await call('GET', '/cash-sessions/current')).data as { version: number; totals: { expectedCash: string } }
    expect((await call('POST', `/cash-sessions/${id}/close`, { body: { countedCash: current.totals.expectedCash, version: current.version } })).status).toBe(200)
    expect((await collect(id, 1, [{ method: 'CASH', amount: '1.00' }], { sessionVersion: current.version + 1 })).status).toBe(409)
  })

  it('close: signed difference, notes required if it does not balance, 409 if already closed or the version is old', async () => {
    const id = (await open('2000.00')).data.id as string
    await collect(id, 1, [{ method: 'CASH', amount: '500.00' }])
    const close = (body: Json) => call('POST', `/cash-sessions/${id}/close`, { body })
    expect((await close({ countedCash: '2400.00', version: 0 })).status).toBe(409)
    const noNotes = await close({ countedCash: '2400.00', version: 1 })
    expect(noNotes.status).toBe(400)
    expect(JSON.stringify(noNotes)).toContain('notes:')
    const ok = await close({ countedCash: '2400.00', version: 1, notes: 'Faltan 100' })
    expect(ok.status).toBe(200)
    expect(ok.data).toMatchObject({ status: 'CLOSED', countedCash: '2400.00', difference: '-100.00', closedAt: NOW.toISOString() })
    expect((ok.data.totals as Json).expectedCash).toBe('2500.00')
    expect((await close({ countedCash: '2500.00', version: 2 })).status).toBe(409)
    const detail = (await call('GET', `/cash-sessions/${id}`)).data as { collections: Json[] }
    expect(detail.collections).toHaveLength(1)
  })
})
