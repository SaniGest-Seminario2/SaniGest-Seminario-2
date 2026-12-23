import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { EXCESS_OVER_CASH } from '@/features/cash/model/cashMath'
import { apiUrl, server } from '@/test/server'
import { createCashHandlers, resetCashMock } from './cash'
import { resetCustomersMock } from './customers'
import { createReceivablesHandlers, resetReceivablesMock } from './receivables'

/** Hora fija: el mock fecha sus datos y sus turnos respecto de ella. */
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
/** Facturas del mock de cuentas por cobrar: 1 = FAC-900002 (RD$ 4,130.00) y 11 = FAC-900012 (RD$ 2,950.00). */
const invoiceId = (i: number) => `00000000-0000-4000-d000-0001${String(i).padStart(8, '0')}`

async function call(method: string, path: string, { body, key, token = 't' }: { body?: unknown; key?: string; token?: string } = {}) {
  const headers: Record<string, string> = { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' }
  if (method === 'POST') headers['Idempotency-Key'] = key ?? crypto.randomUUID()
  const response = await fetch(apiUrl(`/companies/1${path}`), { method, headers, body: body === undefined ? undefined : JSON.stringify(body) })
  const json = await response.json() as { data: unknown }
  return { status: response.status, data: json.data as Json & { [k: string]: unknown } }
}
const open = (openingFloat = '2000.00', opts = {}) => call('POST', '/cash-sessions', { body: { openingFloat }, ...opts })
const invoice = async (i: number) => (await call('GET', `/receivables/${invoiceId(i)}`)).data as Json & { balance: string; invoiceVersion: number }

async function collect(sessionId: string, i: number, tenders: Json[], extra: Json = {}, key?: string) {
  const inv = await invoice(i)
  const current = (await call("GET", `/cash-sessions/${sessionId}`)).data as { version: number }
  return call('POST', `/cash-sessions/${sessionId}/collections`, {
    body: { invoiceId: invoiceId(i), invoiceVersion: inv.invoiceVersion, tenders, sessionVersion: current.version, ...extra }, key,
  })
}

describe('mock de caja', () => {
  it('un turno cerrado previo con diferencia negativa; las facturas son las de cuentas por cobrar', async () => {
    expect((await call('GET', '/cash-sessions/current')).status).toBe(404)
    const history = (await call('GET', '/cash-sessions?status=CLOSED')).data as { items: Json[] }
    expect(history.items).toHaveLength(1)
    expect(history.items[0]).toMatchObject({ status: 'CLOSED', difference: '-150.00', number: 'CAJ-000001' })
  })

  it('un turno abierto por usuario: el segundo es 409; otro usuario abre el suyo', async () => {
    const first = await open()
    expect(first.status).toBe(201)
    expect(first.data).toMatchObject({ number: 'CAJ-000002', status: 'OPEN', openingFloat: '2000.00', openedAt: NOW.toISOString() })
    expect((await open()).status).toBe(409)
    expect((await open('0.00', { token: 'otro' })).status).toBe(201)
    expect((await open('-1')).status).toBe(400)
  })

  it('idempotencia: la misma clave devuelve el mismo turno y el mismo cobro', async () => {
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

  it('cobro con varios medios y cambio: aplicado, saldo, totales y versión del turno', async () => {
    const id = (await open('2000.00')).data.id as string
    // FAC-900012: RD$ 2,950.00.
    const r = await collect(id, 11, [{ method: 'CARD', amount: '2000.00' }, { method: 'CASH', amount: '1000.00' }], { notes: 'ok' })
    expect(r.status).toBe(201)
    expect(r.data.collection).toMatchObject({ received: '3000.00', applied: '2950.00', change: '50.00', number: 'RCJ-000002' })
    expect(r.data.invoice).toMatchObject({ balance: '0.00', paymentStatus: 'PAID' })
    expect(r.data.session).toMatchObject({
      version: 1, totals: { collected: '2950.00', cash: '1000.00', cashChange: '50.00', netCash: '950.00', otherMethods: '2000.00', expectedCash: '2950.00', count: 1 },
    })
    // Un pago real de factura por medio, con el cambio descontado del efectivo.
    const payments = ((await call('GET', `/receivables/${invoiceId(11)}`)).data as { payments: Json[] }).payments
    expect(payments.map((p) => [p.method, p.amount])).toEqual([['CARD', '2000.00'], ['CASH', '950.00']])
  })

  it('reglas: excedente sin efectivo, referencia, 1–5 medios', async () => {
    const id = (await open()).data.id as string
    const excess = await collect(id, 11, [{ method: 'CARD', amount: '3000.00' }])
    expect(excess.status).toBe(400)
    expect(JSON.stringify(excess)).toContain(`tenders: ${EXCESS_OVER_CASH}`)
    const ref = await collect(id, 11, [{ method: 'TRANSFER', amount: '10.00' }])
    expect(JSON.stringify(ref)).toContain('tenders[0].reference')
    expect((await collect(id, 11, [])).status).toBe(400)
    expect((await collect(id, 11, Array.from({ length: 6 }, () => ({ method: 'CASH', amount: '1.00' })))).status).toBe(400)
  })

  it('409: factura pagada, versión de factura o de turno vieja y turno cerrado', async () => {
    const id = (await open()).data.id as string
    expect((await collect(id, 11, [{ method: 'CASH', amount: '2950.00' }])).status).toBe(201)
    expect((await collect(id, 11, [{ method: 'CASH', amount: '1.00' }])).status).toBe(409)
    expect((await collect(id, 1, [{ method: 'CASH', amount: '1.00' }], { invoiceVersion: 0 })).status).toBe(409)
    expect((await collect(id, 1, [{ method: 'CASH', amount: '1.00' }], { sessionVersion: 0 })).status).toBe(409)
    const current = (await call('GET', '/cash-sessions/current')).data as { version: number; totals: { expectedCash: string } }
    expect((await call('POST', `/cash-sessions/${id}/close`, { body: { countedCash: current.totals.expectedCash, version: current.version } })).status).toBe(200)
    expect((await collect(id, 1, [{ method: 'CASH', amount: '1.00' }], { sessionVersion: current.version + 1 })).status).toBe(409)
  })

  it('cierre: diferencia con signo, notas obligatorias si no cuadra, 409 si ya está cerrado o la versión es vieja', async () => {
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
