import { delay, http, HttpResponse } from 'msw'
import { supplierFieldsSchema, type SupplierFormInput } from '@/features/suppliers/model/schemas'
import type { CreateSupplierRequest, SupplierBody } from '@/features/suppliers/model/types'
import { apiBaseUrl } from '@/shared/config/env'

/**
 * Backend simulado de proveedores (VITE_MOCK_SUPPLIERS), fiel al contrato de docs/api/suppliers.md que implementa
 * purchasing-service, para trabajar sin el backend levantado. Valida con el mismo esquema
 * que el formulario y agrega las reglas propias del contrato (tipos, plazo prohibido con Contado). Los proveedores
 * viven en memoria por empresa: se pierden al recargar.
 */

export const MOCK_LATENCY_MS = 400
/** Usuario ficticio que figura como autor de los altas simuladas. */
export const MOCK_CREATED_BY = '00000000-0000-4000-8000-00000000500a'

const CREDIT_TERM_REQUIRED = 'Es obligatorio cuando la condición de pago es a crédito'
const CREDIT_TERM_FORBIDDEN = 'No aplica cuando la condición de pago es de contado'
const ALLOWED = new Set<string>([
  'name', 'taxId', 'contactName', 'phone', 'email', 'address', 'supplyType', 'category', 'paymentTerm',
  'creditTermDays', 'status', 'notes',
])
const TEXT = ['name', 'taxId', 'contactName', 'phone', 'email', 'address', 'notes'] as const
const ENUMS = ['supplyType', 'category', 'paymentTerm', 'status'] as const

const store = new Map<number, SupplierBody[]>()

/** Vacía la memoria (entre tests). */
export function resetSuppliersMock(): void {
  store.clear()
}

const respond = (status: number, success: boolean, message: string, data: unknown) =>
  HttpResponse.json({ success, message, data }, { status })

/** Devuelve los errores como `campo: mensaje` (uno por campo), o el cuerpo ya con los valores por defecto. */
export function validateCreateSupplier(raw: unknown): { errors: string[] } | { request: Required<Pick<CreateSupplierRequest, 'name' | 'supplyType' | 'paymentTerm' | 'status'>> & CreateSupplierRequest } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { errors: ['body: Debe ser un objeto JSON'] }
  const body = raw as Record<string, unknown>
  const errors = new Map<string, string>()
  for (const key of Object.keys(body)) if (!ALLOWED.has(key)) errors.set(key, 'campo no permitido')
  for (const key of [...TEXT, ...ENUMS]) {
    if (body[key] !== undefined && typeof body[key] !== 'string') errors.set(key, 'Debe ser texto')
  }
  const days = body.creditTermDays
  if (days !== undefined && !Number.isInteger(days)) errors.set('creditTermDays', 'Debe ser un número entero')
  if (typeof body.taxId === 'string' && !/^[0-9]+$/.test(body.taxId)) errors.set('taxId', 'Debe contener solo dígitos')
  if (typeof body.email === 'string' && body.email !== body.email.toLowerCase()) errors.set('email', 'Debe estar en minúsculas')

  const text = (key: string, fallback = '') => (typeof body[key] === 'string' ? body[key] : fallback)
  const input: SupplierFormInput = {
    name: text('name'), taxId: text('taxId'), contactName: text('contactName'), phone: text('phone'),
    email: text('email'), address: text('address'), notes: text('notes'),
    supplyType: text('supplyType', 'BOTH') as SupplierFormInput['supplyType'],
    category: text('category') as SupplierFormInput['category'],
    paymentTerm: text('paymentTerm', 'CASH') as SupplierFormInput['paymentTerm'],
    status: text('status', 'ACTIVE') as SupplierFormInput['status'],
    creditTermDays: typeof days === 'number' ? (String(days) as SupplierFormInput['creditTermDays']) : '',
  }
  const parsed = supplierFieldsSchema.safeParse(input)
  if (!parsed.success) {
    for (const issue of parsed.error.issues) {
      const field = String(issue.path[0])
      if (!errors.has(field)) errors.set(field, issue.message)
    }
  }
  if (body.category === '') errors.set('category', 'Categoría no válida')
  if (!errors.has('paymentTerm') && !errors.has('creditTermDays')) {
    if (input.paymentTerm === 'CASH' && days !== undefined) errors.set('creditTermDays', CREDIT_TERM_FORBIDDEN)
    if (input.paymentTerm !== 'CASH' && days === undefined) errors.set('creditTermDays', CREDIT_TERM_REQUIRED)
  }
  if (errors.size > 0 || !parsed.success) return { errors: [...errors].map(([field, message]) => `${field}: ${message}`) }

  const v = parsed.data
  const request: Required<Pick<CreateSupplierRequest, 'name' | 'supplyType' | 'paymentTerm' | 'status'>> & CreateSupplierRequest = {
    name: v.name, supplyType: v.supplyType, paymentTerm: v.paymentTerm, status: v.status,
  }
  if (v.taxId) request.taxId = v.taxId
  if (v.contactName) request.contactName = v.contactName
  if (v.phone) request.phone = v.phone
  if (v.email) request.email = v.email
  if (v.address) request.address = v.address
  if (v.category) request.category = v.category
  if (typeof days === 'number') request.creditTermDays = days as CreateSupplierRequest['creditTermDays']
  if (v.notes) request.notes = v.notes
  return { request }
}

function parseCompanyId(raw: unknown): number | null {
  const id = Number(raw)
  return Number.isInteger(id) && id > 0 ? id : null
}

export function createSuppliersHandlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  return [
    http.post(`${apiBaseUrl}/companies/:companyId/suppliers`, async ({ params, request }) => {
      await delay(latencyMs)
      if (!request.headers.get('Authorization')) return respond(401, false, 'No autenticado', null)
      const companyId = parseCompanyId(params.companyId)
      if (companyId === null) return respond(400, false, 'Error de validación', 'companyId: Debe ser un entero positivo')

      let body: unknown
      try {
        body = await request.json()
      } catch {
        return respond(400, false, 'Error de validación', 'body: El cuerpo no es JSON válido')
      }
      const result = validateCreateSupplier(body)
      if ('errors' in result) return respond(400, false, 'Error de validación', result.errors.join('; '))

      const suppliers = store.get(companyId) ?? []
      const { taxId } = result.request
      if (taxId && suppliers.some((s) => s.taxId === taxId)) {
        return respond(409, false, 'Ya existe un proveedor con ese documento en la empresa', null)
      }
      const now = new Date().toISOString()
      const created: SupplierBody = {
        ...result.request, id: crypto.randomUUID(), companyId, createdBy: MOCK_CREATED_BY, createdAt: now, updatedAt: now,
      }
      store.set(companyId, [...suppliers, created])
      return respond(201, true, 'Proveedor registrado correctamente', created)
    }),
  ]
}
