import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { apiUrl, server } from '@/test/server'
import { createCustomersHandlers, CUSTOMERS_SEED_EXTRA, resetCustomersMock, validateCustomer } from './customers'
import { createSuppliersHandlers, resetSuppliersMock } from './suppliers'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
beforeEach(() => server.use(...createCustomersHandlers({ latencyMs: 0 }), ...createSuppliersHandlers({ latencyMs: 0 })))
afterEach(() => { server.resetHandlers(); resetCustomersMock(); resetSuppliersMock() })
afterAll(() => server.close())

type Json = Record<string, unknown>

async function callEndpoint(method: string, path: string, body?: unknown) {
  const response = await fetch(apiUrl(`/companies/${path}`), {
    method, headers: { Authorization: 'Bearer t', 'Content-Type': 'application/json' }, body: body === undefined ? undefined : JSON.stringify(body),
  })
  const json = await response.json() as { message: string; data: unknown }
  return { status: response.status, message: json.message, data: json.data as Json, detail: json.data as string }
}

const firstTwo = async (resource: string) => {
  const { data } = await callEndpoint('GET', `1/${resource}?size=2`)
  return data.items as Json[]
}

describe.each([
  { resource: 'customers', body: { customerType: 'INDIVIDUAL', fullName: 'Nuevo' }, nameKey: 'fullName', phoneKey: 'primaryPhone' },
  { resource: 'suppliers', body: { name: 'Nuevo', taxId: '401007551', category: 'MAINTENANCE' }, nameKey: 'name', phoneKey: 'phone' },
])('$resource mock: detail and editing', ({ resource, body, nameKey, phoneKey }) => {
  it('GET: detail with version; 404 if it does not exist in that company', async () => {
    const [row] = await firstTwo(resource)
    const detail = await callEndpoint('GET', `1/${resource}/${String(row.id)}`)
    expect(detail.status).toBe(200)
    const { outstandingBalance, ...fields } = row
    expect(detail.data).toMatchObject({ ...fields, companyId: 1, version: 0 })
    // A customer's record does not carry it.
    expect(detail.data.outstandingBalance ?? null).toBe(outstandingBalance)
    expect((await callEndpoint('GET', `2/${resource}/${String(row.id)}`)).status).toBe(404)
    expect((await callEndpoint('PUT', `2/${resource}/${String(row.id)}`, { ...body, version: 0 })).status).toBe(404)
  })

  it('PUT: replaces everything, increments the version and is reflected in the list', async () => {
    const [row] = await firstTwo(resource)
    const path = `1/${resource}/${String(row.id)}`
    const updated = await callEndpoint('PUT', path, { ...body, version: 0 })
    expect(updated.status).toBe(200)
    expect(updated.data).toMatchObject({ [nameKey]: 'Nuevo', version: 1, id: row.id })
    expect(updated.data.outstandingBalance ?? null).toBe(row.outstandingBalance)
    // The optional ones that were not sent stay empty.
    expect(updated.data[phoneKey] ?? null).toBeNull()
    expect(updated.data.taxId ?? null).toBe((body as Json).taxId ?? null)
    expect((await callEndpoint('GET', path)).data).toEqual(updated.data)
    expect((await callEndpoint('GET', `1/${resource}?q=Nuevo`)).data).toMatchObject({ totalElements: 1 })
  })

  it("PUT: 409 with the old version or another record's document, with the same message; its own is allowed", async () => {
    const [row, other] = await firstTwo(resource)
    const path = `1/${resource}/${String(row.id)}`
    expect((await callEndpoint('PUT', path, { ...body, taxId: row.taxId, version: 0 })).status).toBe(200)
    const stale = await callEndpoint('PUT', path, { ...body, taxId: row.taxId, version: 0 })
    const duplicated = await callEndpoint('PUT', path, { ...body, taxId: other.taxId, version: 1 })
    expect([stale.status, duplicated.status]).toEqual([409, 409])
    expect(stale.message).toBe(duplicated.message)
    expect((await callEndpoint('GET', path)).data.version).toBe(1)
  })

  it('PUT: 400 with the creation rules and the version required', async () => {
    const [row] = await firstTwo(resource)
    const path = `1/${resource}/${String(row.id)}`
    const invalid = await callEndpoint('PUT', path, { ...body, [nameKey]: '', taxId: '401007552', extra: 'x' })
    expect(invalid.status).toBe(400)
    expect(invalid.detail).toBe(`extra: campo no permitido; ${nameKey}: Es obligatorio; `
      + 'taxId: Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido; version: Es obligatorio')
    expect((await callEndpoint('PUT', path, { ...body, version: '0' })).detail).toBe('version: Debe ser un número entero')
  })
})

describe('customers mock: list and summary', () => {
  it('filters, searches and paginates over the same store', async () => {
    const total = 3 + CUSTOMERS_SEED_EXTRA
    expect((await callEndpoint('GET', '1/customers?size=10')).data).toMatchObject({ totalElements: total, totalPages: Math.ceil(total / 10) })
    const inactive = (await callEndpoint('GET', '1/customers?status=INACTIVE&size=100')).data.items as Json[]
    expect(inactive.length).toBeGreaterThan(0)
    expect(inactive.every((customer) => customer.status === 'INACTIVE')).toBe(true)
    expect((await callEndpoint('GET', '1/customers?q=angel')).data.items).toEqual([expect.objectContaining({ fullName: 'Ángel Manuel Francis Santana' })])
    expect((await callEndpoint('GET', '1/customers?size=0')).status).toBe(400)
  })

  it('the summary matches the list', async () => {
    const items = (await callEndpoint('GET', '1/customers?size=100')).data.items as Json[]
    const cents = items.map((customer) => Math.round(Number(customer.outstandingBalance ?? 0) * 100))
    expect((await callEndpoint('GET', '1/customers/summary')).data).toEqual({
      totalCustomers: items.length,
      activeCustomers: items.filter((current) => current.status === 'ACTIVE').length,
      customersWithBalance: cents.filter((cents) => cents > 0).length,
      outstandingBalance: (cents.reduce((left, right) => left + right, 0) / 100).toFixed(2),
    })
  })

  it('the sample data passes validation: it can be edited without touching anything else', async () => {
    for (const { id } of (await callEndpoint('GET', '1/customers?size=100')).data.items as Json[]) {
      const { data } = await callEndpoint('GET', `1/customers/${String(id)}`)
      const editable = Object.fromEntries(Object.entries(data).filter(([key, value]) => value !== null
        && !['id', 'companyId', 'createdBy', 'createdAt', 'updatedAt', 'version', 'outstandingBalance'].includes(key)))
      expect(validateCustomer(editable)).not.toHaveProperty('errors')
    }
  })
})
