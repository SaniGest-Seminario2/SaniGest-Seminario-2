import { http } from 'msw'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { apiUrl, server } from '@/test/server'
import { createSuppliersHandlers, resetSuppliersMock, validateCreateSupplier } from './suppliers'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => { server.resetHandlers(); resetSuppliersMock() })
afterAll(() => server.close())

const post = (companyId: number, body: unknown, auth = 'Bearer t') => fetch(apiUrl(`/companies/${companyId}/suppliers`), {
  method: 'POST', headers: { 'Content-Type': 'application/json', ...(auth ? { Authorization: auth } : {}) }, body: JSON.stringify(body),
})

describe('mock de proveedores', () => {
  it('valida como el contrato: campo: mensaje', () => {
    const result = validateCreateSupplier({ name: '', taxId: '401007552', paymentTerm: 'CREDIT', extra: 1 })
    expect('errors' in result && result.errors).toEqual([
      'extra: campo no permitido', 'name: Es obligatorio',
      'taxId: Debe ser una cédula (11 dígitos) o un RNC (9 dígitos) válido',
      'creditTermDays: Es obligatorio cuando la condición de pago es a crédito',
    ])
    const cash = validateCreateSupplier({ name: 'Sol', paymentTerm: 'CASH', creditTermDays: 30 })
    expect('errors' in cash && cash.errors).toEqual(['creditTermDays: No aplica cuando la condición de pago es de contado'])
    expect('errors' in validateCreateSupplier({ name: 'Sol', taxId: '401-00755-1' })).toBe(true)
  })

  it('201 con valores por defecto, 409 con el documento repetido en la misma empresa, 401 sin token', async () => {
    server.use(...createSuppliersHandlers({ latencyMs: 0 }))
    const created = await post(1, { name: 'Sol', taxId: '401007551' })
    expect(created.status).toBe(201)
    const body = await created.json() as { message: string; data: Record<string, unknown> }
    expect(body.message).toBe('Proveedor registrado correctamente')
    expect(body.data).toMatchObject({ name: 'Sol', taxId: '401007551', supplyType: 'BOTH', paymentTerm: 'CASH', status: 'ACTIVE', companyId: 1 })
    expect((await post(1, { name: 'Otro', taxId: '401007551' })).status).toBe(409)
    expect((await post(2, { name: 'Otro', taxId: '401007551' })).status).toBe(201)
    expect((await post(1, { name: 'Sin token' }, '')).status).toBe(401)
    const invalid = await post(1, { name: 'Sol', paymentTerm: 'BOTH' })
    expect(invalid.status).toBe(400)
    expect((await invalid.json() as { data: string }).data).toBe('creditTermDays: Es obligatorio cuando la condición de pago es a crédito')
    // Sin handler de otra ruta: no la intercepta.
    server.use(http.get(apiUrl('/x'), () => new Response(null, { status: 204 })))
  })
})
