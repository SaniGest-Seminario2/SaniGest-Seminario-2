import { http } from 'msw'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { apiUrl, server } from '@/test/server'
import type { SupplierListItem } from '@/types/suppliers'
import type { Page } from '@/types/api'
import { createSuppliersHandlers, resetSuppliersMock, SEED_EXTRA, validateCreateSupplier } from './suppliers'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => { server.resetHandlers(); resetSuppliersMock() })
afterAll(() => server.close())

const VALID = { name: 'Sol', taxId: '401007551', category: 'MAINTENANCE' }

const postRecord = (companyId: number, body: unknown, auth = 'Bearer t') => fetch(apiUrl(`/companies/${companyId}/suppliers`), {
  method: 'POST', headers: { 'Content-Type': 'application/json', ...(auth ? { Authorization: auth } : {}) }, body: JSON.stringify(body),
})

describe('suppliers mock', () => {
  it('validates like the contract: field: message', () => {
    const result = validateCreateSupplier({ name: '', taxId: '401007552', category: 'MAINTENANCE', paymentTerm: 'CREDIT', extra: 1 })
    expect('errors' in result && result.errors).toEqual([
      'extra: campo no permitido', 'name: Es obligatorio',
      'taxId: Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido',
      'creditTermDays: Es obligatorio cuando la condición de pago es a crédito',
      'phone: Con crédito, indica un teléfono o un correo',
    ])
    const cash = validateCreateSupplier({ ...VALID, paymentTerm: 'CASH', creditTermDays: 30 })
    expect('errors' in cash && cash.errors).toEqual(['creditTermDays: No aplica cuando la condición de pago es de contado'])
    expect('errors' in validateCreateSupplier({ ...VALID, taxId: '401-00755-1' })).toBe(true)
  })

  it('201 with default values, 409 with the document repeated in the same company, 401 without a token', async () => {
    server.use(...createSuppliersHandlers({ latencyMs: 0 }))
    const created = await postRecord(1, VALID)
    expect(created.status).toBe(201)
    const body = await created.json() as { message: string; data: Record<string, unknown> }
    expect(body.message).toBe('Proveedor registrado correctamente')
    expect(body.data).toMatchObject({ name: 'Sol', taxId: '401007551', supplyType: 'BOTH', paymentTerm: 'CASH', status: 'ACTIVE', companyId: 1 })
    expect((await postRecord(1, { ...VALID, name: 'Otro' })).status).toBe(409)
    expect((await postRecord(2, { ...VALID, name: 'Otro' })).status).toBe(201)
    expect((await postRecord(1, { name: 'Sin token' }, '')).status).toBe(401)
    const invalid = await postRecord(1, { ...VALID, paymentTerm: 'BOTH' })
    expect(invalid.status).toBe(400)
    expect((await invalid.json() as { data: string }).data).toBe('creditTermDays: Es obligatorio cuando la condición de pago es a crédito; phone: Con crédito, indica un teléfono o un correo')
    // Without a handler for another route: it does not intercept it.
    server.use(http.get(apiUrl('/x'), () => new Response(null, { status: 204 })))
  })
})

type ListBody = { success: boolean; message: string; data: Page<SupplierListItem> }

async function listRecords(companyId: number, query = ''): Promise<ListBody['data']> {
  const response = await fetch(apiUrl(`/companies/${companyId}/suppliers${query}`), { headers: { Authorization: 'Bearer t' } })
  expect(response.status).toBe(200)
  return ((await response.json()) as ListBody).data
}

const namesOf = (page: Page<SupplierListItem>) => page.items.map((supplier) => supplier.name)
const TOTAL = 3 + SEED_EXTRA

describe('suppliers mock: list', () => {
  it('starts with the mockup rows and deterministic data (inactive, without contact or balance)', async () => {
    server.use(...createSuppliersHandlers({ latencyMs: 0 }))
    const all = await listRecords(1, '?size=100')
    expect(all.totalElements).toBe(TOTAL)
    const supplier = all.items.find((currentSupplier) => currentSupplier.name === 'OfiCentro Dominicana')
    expect(supplier).toMatchObject({ contactName: 'Laura Méndez', phone: '(809) 555-0118', outstandingBalance: '21450.00', status: 'ACTIVE' })
    expect(all.items.some((currentSupplier) => currentSupplier.status === 'INACTIVE')).toBe(true)
    expect(all.items.some((currentSupplier) => currentSupplier.contactName === null)).toBe(true)
    expect(all.items.some((currentSupplier) => currentSupplier.phone === null)).toBe(true)
    expect(all.items.some((currentSupplier) => currentSupplier.outstandingBalance === null)).toBe(true)
    resetSuppliersMock()
    expect(await listRecords(1, '?size=100')).toEqual(all)
  })

  it('searches by name, contact, phone, document without dashes and category', async () => {
    server.use(...createSuppliersHandlers({ latencyMs: 0 }))
    expect(namesOf(await listRecords(1, '?q=oficentro'))).toEqual(['OfiCentro Dominicana'])
    expect(namesOf(await listRecords(1, '?q=rafael'))).toEqual(['Servicios Técnicos del Este'])
    expect(namesOf(await listRecords(1, '?q=555-0133'))).toEqual(['Comercial La Duarte'])
    const all = await listRecords(1, '?size=100')
    const taxId = all.items[0].taxId as string
    const dashed = `${taxId.slice(0, 1)}-${taxId.slice(1, 3)}-${taxId.slice(3)}`
    expect((await listRecords(1, `?q=${encodeURIComponent(dashed)}`)).items.map((supplier) => supplier.taxId)).toEqual([taxId])
    const maintenance = await listRecords(1, '?q=mantenimiento&size=100')
    expect(maintenance.totalElements).toBe(all.items.filter((supplier) => supplier.category === 'MAINTENANCE').length)
    expect(maintenance.items.every((supplier) => supplier.category === 'MAINTENANCE')).toBe(true)
    // Ignoring accents, like the server.
    expect((await listRecords(1, '?q=tecnologicos&size=100')).items.every((supplier) => supplier.category === 'TECHNOLOGY_EQUIPMENT')).toBe(true)
  })

  it('filters by status, sorts and paginates', async () => {
    server.use(...createSuppliersHandlers({ latencyMs: 0 }))
    const inactive = await listRecords(1, '?status=INACTIVE&size=100')
    expect(inactive.totalElements).toBeGreaterThan(0)
    expect(inactive.items.every((supplier) => supplier.status === 'INACTIVE')).toBe(true)
    const active = await listRecords(1, '?status=ACTIVE&size=100')
    expect(active.totalElements + inactive.totalElements).toBe(TOTAL)

    const byName = namesOf(await listRecords(1, '?size=100'))
    expect(byName).toEqual([...byName].sort((left, right) => left.toLowerCase().localeCompare(right.toLowerCase(), 'es')))
    expect(namesOf(await listRecords(1, '?sort=createdAt,desc&size=1'))[0]).not.toBe('OfiCentro Dominicana')
    expect(namesOf(await listRecords(1, '?sort=createdAt,desc&size=100')).at(-1)).toBe('OfiCentro Dominicana')

    const first = await listRecords(1, '?size=10')
    const last = await listRecords(1, '?size=10&page=2')
    expect(first).toMatchObject({ page: 0, size: 10, totalElements: TOTAL, totalPages: Math.ceil(TOTAL / 10) })
    expect(first.items).toHaveLength(10)
    expect(last.items).toHaveLength(TOTAL - 20)
    expect(byName.slice(20, 30)).toEqual(namesOf(last))
  })

  it("the created supplier appears in its company's list and not in another's", async () => {
    server.use(...createSuppliersHandlers({ latencyMs: 0 }))
    expect((await postRecord(1, { ...VALID, name: 'Zeta Proveedora' })).status).toBe(201)
    expect((await listRecords(1, '?q=zeta')).items).toEqual([expect.objectContaining({
      name: 'Zeta Proveedora', taxId: '401007551', contactName: null, outstandingBalance: null, status: 'ACTIVE',
    })])
    expect((await listRecords(1, '?size=100')).totalElements).toBe(TOTAL + 1)
    expect((await listRecords(2, '?q=zeta')).totalElements).toBe(0)
  })

  it('400 with invalid parameters and 401 without a token', async () => {
    server.use(...createSuppliersHandlers({ latencyMs: 0 }))
    const bad = await fetch(apiUrl(`/companies/1/suppliers?size=500&status=active&sort=name,desc&q=${'a'.repeat(101)}`), {
      headers: { Authorization: 'Bearer t' },
    })
    expect(bad.status).toBe(400)
    expect(((await bad.json()) as { data: string }).data).toBe('q: No debe superar 100 caracteres; '
      + 'size: Debe ser un entero entre 1 y 100; status: Valor no permitido. Valores: ACTIVE, INACTIVE; '
      + 'sort: Valor no permitido. Valores: name,asc, createdAt,desc')
    expect((await fetch(apiUrl('/companies/1/suppliers'))).status).toBe(401)
  })
})
