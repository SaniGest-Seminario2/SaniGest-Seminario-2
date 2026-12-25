import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { apiUrl, server } from '@/test/server'
import { createCustomersHandlers, CUSTOMERS_SEED_EXTRA, resetCustomersMock, validateCustomer } from './customers'
import { createSuppliersHandlers, resetSuppliersMock } from './suppliers'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => server.use(...createCustomersHandlers({ latencyMs: 0 }), ...createSuppliersHandlers({ latencyMs: 0 })))
afterEach(() => { server.resetHandlers(); resetCustomersMock(); resetSuppliersMock() })
afterAll(() => server.close())

type Json = Record<string, unknown>

async function call(method: string, path: string, body?: unknown) {
  const response = await fetch(apiUrl(`/companies/${path}`), {
    method, headers: { Authorization: 'Bearer t', 'Content-Type': 'application/json' }, body: body === undefined ? undefined : JSON.stringify(body),
  })
  const json = await response.json() as { message: string; data: unknown }
  return { status: response.status, message: json.message, data: json.data as Json, detail: json.data as string }
}

const firstTwo = async (resource: string) => {
  const { data } = await call('GET', `1/${resource}?size=2`)
  return data.items as Json[]
}

describe.each([
  { resource: 'customers', body: { customerType: 'INDIVIDUAL', fullName: 'Nuevo' }, nameKey: 'fullName', phoneKey: 'primaryPhone' },
  { resource: 'suppliers', body: { name: 'Nuevo', taxId: '401007551', category: 'MAINTENANCE' }, nameKey: 'name', phoneKey: 'phone' },
])('mock de $resource: detalle y edición', ({ resource, body, nameKey, phoneKey }) => {
  it('GET: detalle con versión; 404 si no existe en esa empresa', async () => {
    const [row] = await firstTwo(resource)
    const detail = await call('GET', `1/${resource}/${String(row.id)}`)
    expect(detail.status).toBe(200)
    expect(detail.data).toMatchObject({ ...row, companyId: 1, version: 0 })
    expect((await call('GET', `2/${resource}/${String(row.id)}`)).status).toBe(404)
    expect((await call('PUT', `2/${resource}/${String(row.id)}`, { ...body, version: 0 })).status).toBe(404)
  })

  it('PUT: reemplaza todo, incrementa la versión y se refleja en el listado', async () => {
    const [row] = await firstTwo(resource)
    const path = `1/${resource}/${String(row.id)}`
    const updated = await call('PUT', path, { ...body, version: 0 })
    expect(updated.status).toBe(200)
    expect(updated.data).toMatchObject({ [nameKey]: 'Nuevo', version: 1, id: row.id, outstandingBalance: row.outstandingBalance })
    // Los opcionales que no se enviaron quedan vacíos.
    expect(updated.data[phoneKey] ?? null).toBeNull()
    expect(updated.data.taxId ?? null).toBe((body as Json).taxId ?? null)
    expect((await call('GET', path)).data).toEqual(updated.data)
    expect((await call('GET', `1/${resource}?q=Nuevo`)).data).toMatchObject({ totalElements: 1 })
  })

  it('PUT: 409 con la versión vieja o el documento de otro, con el mismo mensaje; el propio se permite', async () => {
    const [row, other] = await firstTwo(resource)
    const path = `1/${resource}/${String(row.id)}`
    expect((await call('PUT', path, { ...body, taxId: row.taxId, version: 0 })).status).toBe(200)
    const stale = await call('PUT', path, { ...body, taxId: row.taxId, version: 0 })
    const duplicated = await call('PUT', path, { ...body, taxId: other.taxId, version: 1 })
    expect([stale.status, duplicated.status]).toEqual([409, 409])
    expect(stale.message).toBe(duplicated.message)
    expect((await call('GET', path)).data.version).toBe(1)
  })

  it('PUT: 400 con las reglas del alta y versión obligatoria', async () => {
    const [row] = await firstTwo(resource)
    const path = `1/${resource}/${String(row.id)}`
    const invalid = await call('PUT', path, { ...body, [nameKey]: '', taxId: '401007552', extra: 'x' })
    expect(invalid.status).toBe(400)
    expect(invalid.detail).toBe(`extra: campo no permitido; ${nameKey}: Es obligatorio; `
      + 'taxId: Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido; version: Es obligatorio')
    expect((await call('PUT', path, { ...body, version: '0' })).detail).toBe('version: Debe ser un número entero')
  })
})

describe('mock de clientes: listado y resumen', () => {
  it('filtra, busca y pagina sobre el mismo almacén', async () => {
    const total = 3 + CUSTOMERS_SEED_EXTRA
    expect((await call('GET', '1/customers?size=10')).data).toMatchObject({ totalElements: total, totalPages: Math.ceil(total / 10) })
    const inactive = (await call('GET', '1/customers?status=INACTIVE&size=100')).data.items as Json[]
    expect(inactive.length).toBeGreaterThan(0)
    expect(inactive.every((c) => c.status === 'INACTIVE')).toBe(true)
    expect((await call('GET', '1/customers?q=angel')).data.items).toEqual([expect.objectContaining({ fullName: 'Ángel Manuel Francis Santana' })])
    expect((await call('GET', '1/customers?size=0')).status).toBe(400)
  })

  it('el resumen cuadra con el listado', async () => {
    const items = (await call('GET', '1/customers?size=100')).data.items as Json[]
    const cents = items.map((c) => Math.round(Number(c.outstandingBalance ?? 0) * 100))
    expect((await call('GET', '1/customers/summary')).data).toEqual({
      totalCustomers: items.length,
      activeCustomers: items.filter((c) => c.status === 'ACTIVE').length,
      customersWithBalance: cents.filter((c) => c > 0).length,
      outstandingBalance: (cents.reduce((a, b) => a + b, 0) / 100).toFixed(2),
    })
  })

  it('los datos de ejemplo cumplen la validación: se pueden editar sin tocar nada más', async () => {
    for (const { id } of (await call('GET', '1/customers?size=100')).data.items as Json[]) {
      const { data } = await call('GET', `1/customers/${String(id)}`)
      const editable = Object.fromEntries(Object.entries(data).filter(([key, value]) => value !== null
        && !['id', 'companyId', 'createdBy', 'createdAt', 'updatedAt', 'version', 'outstandingBalance'].includes(key)))
      expect(validateCustomer(editable)).not.toHaveProperty('errors')
    }
  })
})
