import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { AMOUNT_OVER_BALANCE, REFERENCE_REQUIRED } from '@/features/shared-ledger/model/schemas'
import { DATE_BEFORE_DOCUMENT } from '@/features/payables/model/schemas'
import { apiUrl, server } from '@/test/server'
import { createPayablesHandlers, PAYABLES_SEED, payableIdOf, resetPayablesMock } from './payables'
import { resetSuppliersMock } from './suppliers'

/** Fecha fija: el mock fecha sus datos y calcula la antigüedad respecto de ella. */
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
type Row = Json & { purchaseId: string; type: string; balance: string; paymentStatus: string; daysOverdue: number; dueDate: string; supplierId: string }
const idOf = (i: number) => payableIdOf(1, i)

async function call(method: string, path: string, { body, key }: { body?: unknown; key?: string | null } = {}) {
  const headers: Record<string, string> = { Authorization: 'Bearer t', 'Content-Type': 'application/json' }
  if (method === 'POST' && key !== null) headers['Idempotency-Key'] = key ?? crypto.randomUUID()
  const response = await fetch(apiUrl(`/companies/1${path}`), { method, headers, body: body === undefined ? undefined : JSON.stringify(body) })
  return { status: response.status, ...(await response.json() as { data: unknown; message?: string }) }
}
const list = async (query = '') => (await call('GET', `/payables${query}`)).data as { items: Row[]; totalElements: number; summary: Record<string, string> }
const detail = async (i: number) => (await call('GET', `/payables/${idOf(i)}`)).data as Row & { purchaseVersion: number; documentDate: string; payments: Json[] }
const pay = (i: number, body: Json, key?: string) => call('POST', `/purchases/${idOf(i)}/payments`, { body, key })
const valid = (purchaseVersion: number, changes: Json = {}) => ({ amount: '100.00', paymentDate: TODAY, method: 'CASH', account: '00000000-0000-4000-ac00-000100000000', purchaseVersion, ...changes })

describe('mock de cuentas por pagar', () => {
  it('15 cuentas de los tres tipos: por vencer, en cada tramo, 3 parciales y 2 pagadas; proveedores repetidos', async () => {
    const all = await list('?includePaid=true&size=100')
    expect(all.totalElements).toBe(PAYABLES_SEED)
    const count = (f: (r: Row) => boolean) => all.items.filter(f).length
    expect(count((r) => r.paymentStatus === 'PARTIAL')).toBe(3)
    expect(count((r) => r.paymentStatus === 'PAID')).toBe(2)
    expect(new Set(all.items.map((r) => r.type))).toEqual(new Set(['PURCHASE', 'EXPENSE', 'ASSET']))
    expect(new Set(all.items.map((r) => r.supplierId)).size).toBeLessThan(PAYABLES_SEED)
    for (const aging of ['CURRENT', 'D1_30', 'D31_60', 'D61_90', 'D90_PLUS']) {
      expect((await list(`?aging=${aging}`)).totalElements).toBeGreaterThan(0)
    }
  })

  it('por defecto excluye las pagadas; summary sobre el filtro con daysOverdue de "hoy" inyectado', async () => {
    const open = await list()
    expect(open.totalElements).toBe(13)
    const oldest = open.items.find((r) => r.purchaseId === idOf(10)) as Row
    expect(oldest.daysOverdue).toBe(130)
    expect(oldest.dueDate).toBe('2026-08-15')
    expect(open.summary.d90Plus).not.toBe('0.00')
    expect(Object.keys(open.summary).sort()).toEqual(['current', 'd1_30', 'd31_60', 'd61_90', 'd90Plus', 'outstanding', 'overdue', 'paidInRange'])
  })

  it('búsqueda por concepto, factura del proveedor y proveedor; filtro por tipo', async () => {
    expect((await list('?search=toner')).items.map((r) => r.purchaseId)).toEqual([idOf(9)])
    expect((await list('?search=F-10234')).items.map((r) => r.purchaseId)).toEqual([idOf(0)])
    expect((await list('?search=oficentro')).totalElements).toBe(3)
    expect((await list('?type=ASSET')).items.every((r) => r.type === 'ASSET')).toBe(true)
  })

  it('contado y borradores no son cuentas por pagar: 404', async () => {
    expect((await call('GET', `/payables/${idOf(15)}`)).status).toBe(404)
    expect((await call('GET', `/payables/${idOf(16)}`)).status).toBe(404)
    expect((await pay(15, valid(1))).status).toBe(404)
  })

  it('un pago baja el saldo, pasa a PARTIAL y luego a PAID, y sube la versión', async () => {
    const before = await detail(0)
    const first = await pay(0, valid(before.purchaseVersion, { amount: '450.00' }))
    expect(first.status).toBe(201)
    expect(first.data).toMatchObject({ balance: '21000.00', paymentStatus: 'PARTIAL', purchaseVersion: before.purchaseVersion + 1, payment: { number: 'PAG-000007' } })
    const rest = await pay(0, valid(before.purchaseVersion + 1, { amount: '21000.00' }))
    expect(rest.data).toMatchObject({ balance: '0.00', paymentStatus: 'PAID' })
  })

  it('409 si está pagada o la versión no es la vigente', async () => {
    const paid = await detail(13)
    expect((await pay(13, valid(paid.purchaseVersion))).status).toBe(409)
    expect((await pay(0, valid(99))).status).toBe(409)
  })

  it('400: monto mayor que el saldo, referencia con transferencia, fecha anterior al documento, campos de más', async () => {
    const d = await detail(0)
    const message = async (changes: Json) => String((await pay(0, valid(d.purchaseVersion, changes))).data)
    expect(await message({ amount: '21450.01' })).toContain(AMOUNT_OVER_BALANCE)
    expect(await message({ method: 'TRANSFER' })).toContain(REFERENCE_REQUIRED)
    expect(await message({ paymentDate: '2026-01-01' })).toContain(DATE_BEFORE_DOCUMENT)
    expect(await message({ invoiceVersion: 1 })).toContain('campo no permitido')
    expect((await pay(0, valid(d.purchaseVersion), undefined)).status).toBe(201)
  })

  it('idempotencia: la misma clave devuelve el primer resultado sin duplicar', async () => {
    const d = await detail(0)
    const key = crypto.randomUUID()
    const a = await pay(0, valid(d.purchaseVersion), key)
    const b = await pay(0, valid(d.purchaseVersion), key)
    expect(b.data).toEqual(a.data)
    expect((await detail(0)).payments).toHaveLength(1)
    expect((await call('POST', `/purchases/${idOf(0)}/payments`, { body: valid(d.purchaseVersion), key: null })).status).toBe(400)
  })
})
