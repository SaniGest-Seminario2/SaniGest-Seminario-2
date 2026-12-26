import { delay, http } from 'msw'
import { supplierFieldsSchema, type SupplierFormInput } from '@/features/suppliers/model/schemas'
import {
  SUPPLIER_CATEGORIES, SUPPLIER_CATEGORY_LABELS, type CreateSupplierRequest, type SupplierBody,
  type SupplierDetail, type SupplierListItem,
} from '@/features/suppliers/model/types'
import { apiBaseUrl } from '@/shared/config/env'
import { CREDIT_CONTACT_REQUIRED } from '@/shared/forms/fieldSchemas'
import {
  companyOf, fold, listParams, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, pageOf, respond, seedRnc, splitVersion,
} from './support'

/**
 * Backend simulado de proveedores, fiel al contrato de docs/api/suppliers.md: para los tests (MSW en Node) y, con
 * VITE_MOCK_SUPPLIERS, en el navegador. Valida con el mismo esquema que el formulario y agrega las reglas propias del
 * contrato (tipos, plazo prohibido con Contado). Guarda el detalle completo de cada proveedor; el listado se deriva de
 * él. Cada empresa arranca con datos de ejemplo deterministas (las 3 filas de la maqueta y {@link SEED_EXTRA} más),
 * sin `Math.random`.
 */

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

type SeedRow = { name: string; contactName: string | null; phone: string | null; outstandingBalance: string | null }

const store = new Map<number, SupplierDetail[]>()

export const SEED_EXTRA = 25
const SEED_BASE_TIME = Date.UTC(2026, 0, 5, 14)
const DAY_MS = 86_400_000

const MOCKUP_ROWS: ReadonlyArray<SeedRow> = [
  { name: 'OfiCentro Dominicana', contactName: 'Laura Méndez', phone: '(809) 555-0118', outstandingBalance: '21450.00' },
  { name: 'Servicios Técnicos del Este', contactName: 'Rafael Gil', phone: '(829) 555-0168', outstandingBalance: '46800.00' },
  { name: 'Comercial La Duarte', contactName: 'María Santos', phone: '(849) 555-0133', outstandingBalance: '12200.00' },
]
const SEED_NAMES = ['Distribuidora', 'Suministros', 'Ferretería', 'Importadora', 'Inversiones']
const SEED_PLACES = ['del Cibao', 'Caribe', 'Santo Domingo', 'La Romana', 'Quisqueya']
const SEED_CONTACTS = ['Ana Pérez', 'José Rodríguez', 'Carmen Báez', 'Luis Peña', 'Rosa Tavárez']

/** Datos de ejemplo de una empresa: siempre los mismos, para que los tests y las capturas sean reproducibles. */
function seed(companyId: number): SupplierDetail[] {
  const make = (i: number, row: SeedRow, active: boolean): SupplierDetail => {
    const at = new Date(SEED_BASE_TIME + i * DAY_MS).toISOString()
    return {
      id: `00000000-0000-4000-8000-${String(companyId).padStart(4, '0')}${String(i).padStart(8, '0')}`,
      companyId, createdBy: MOCK_CREATED_BY, createdAt: at, updatedAt: at,
      name: row.name, supplyType: 'BOTH', paymentTerm: 'CASH', status: active ? 'ACTIVE' : 'INACTIVE',
      category: SUPPLIER_CATEGORIES[i % SUPPLIER_CATEGORIES.length],
      taxId: seedRnc(i),
      ...(row.contactName ? { contactName: row.contactName } : {}),
      ...(row.phone ? { phone: row.phone } : {}),
      version: 0,
      outstandingBalance: row.outstandingBalance,
    }
  }
  const rows = MOCKUP_ROWS.map((row, i) => make(i, row, true))
  for (let n = 0; n < SEED_EXTRA; n++) {
    const i = MOCKUP_ROWS.length + n
    rows.push(make(i, {
      name: `${SEED_NAMES[n % SEED_NAMES.length]} ${SEED_PLACES[Math.floor(n / SEED_NAMES.length) % SEED_PLACES.length]} ${n + 1}`,
      contactName: n % 4 === 3 ? null : SEED_CONTACTS[n % SEED_CONTACTS.length],
      phone: n % 5 === 4 ? null : `(809) 555-${String(2000 + n * 37).padStart(4, '0')}`,
      outstandingBalance: n % 3 === 2 ? null : `${(n + 1) * 1250}.${String((n * 7) % 100).padStart(2, '0')}`,
    }, n % 6 !== 5))
  }
  return rows
}

function suppliersOf(companyId: number): SupplierDetail[] {
  let rows = store.get(companyId)
  if (!rows) {
    rows = seed(companyId)
    store.set(companyId, rows)
  }
  return rows
}

/** Misma semántica que `SupplierSpecifications` de purchasing-service. */
export function matchesSupplier(s: SupplierDetail, q: string): boolean {
  const text = q.toLowerCase()
  if ([s.name, s.contactName, s.phone].some((v) => v != null && v.toLowerCase().includes(text))) return true
  const digits = q.replace(/[-\s]/g, '')
  if (/^[0-9]+$/.test(digits) && s.taxId?.includes(digits)) return true
  return s.category != null && fold(SUPPLIER_CATEGORY_LABELS[s.category]).includes(fold(q))
}

const toListItem = (s: SupplierDetail): SupplierListItem => ({
  id: s.id, name: s.name, taxId: s.taxId ?? null, contactName: s.contactName ?? null, phone: s.phone ?? null,
  category: s.category ?? null, paymentTerm: s.paymentTerm ?? 'CASH', status: s.status ?? 'ACTIVE',
  outstandingBalance: s.outstandingBalance,
})

/** Para otros mocks (compras): el proveedor de los datos simulados con ese id, si existe. */
export function findMockSupplier(companyId: number, id: string): { name: string; status: string; taxId: string | null } | null {
  const supplier = suppliersOf(companyId).find((s) => s.id === id)
  return supplier ? { name: supplier.name, status: supplier.status ?? 'ACTIVE', taxId: supplier.taxId ?? null } : null
}

/** Para importar saldos: los proveedores con los que se comparan las filas. */
export const mockSuppliers = (companyId: number) => suppliersOf(companyId).map(({ id, name, taxId }) => ({ id, name, taxId: taxId ?? null }))

/** Vacía la memoria (entre tests). */
export function resetSuppliersMock(): void {
  store.clear()
}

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
  if (!errors.has('paymentTerm') && !errors.has('phone') && !errors.has('email') && input.paymentTerm !== 'CASH' && !input.phone.trim() && !input.email.trim()) {
    errors.set('phone', CREDIT_CONTACT_REQUIRED)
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

export function createSuppliersHandlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  const collection = `${apiBaseUrl}/companies/:companyId/suppliers`
  return [
    http.get(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const errors: string[] = []
      const query = listParams(new URL(request.url), errors)
      if (errors.length > 0) return respond(400, false, 'Error de validación', errors.join('; '))
      const matching = suppliersOf(companyId)
        .filter((s) => (!query.status || s.status === query.status) && (!query.q || matchesSupplier(s, query.q)))
      return respond(200, true, 'Proveedores obtenidos', pageOf(matching, query, (s) => s.name, toListItem))
    }),
    http.post(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId

      let body: unknown
      try {
        body = await request.json()
      } catch {
        return respond(400, false, 'Error de validación', 'body: El cuerpo no es JSON válido')
      }
      const result = validateCreateSupplier(body)
      if ('errors' in result) return respond(400, false, 'Error de validación', result.errors.join('; '))

      const suppliers = suppliersOf(companyId)
      const { taxId } = result.request
      if (taxId && suppliers.some((s) => s.taxId === taxId)) {
        return respond(409, false, 'Ya existe un proveedor con ese documento en la empresa', null)
      }
      const now = new Date().toISOString()
      const created: SupplierBody = {
        ...result.request, id: crypto.randomUUID(), companyId, createdBy: MOCK_CREATED_BY, createdAt: now, updatedAt: now,
      }
      // El alta no devuelve versión ni saldo: la respuesta sigue siendo el `SupplierBody` del contrato.
      store.set(companyId, [...suppliers, { ...created, version: 0, outstandingBalance: null }])
      return respond(201, true, 'Proveedor registrado correctamente', created)
    }),
    http.post(`${collection}/import`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { rows, validateOnly } = await request.json() as { rows: unknown[]; validateOnly?: boolean }
      const results = rows.map((row) => validateCreateSupplier(row))
      const errors = results.flatMap((r, i) => ('errors' in r ? r.errors.map((error) => `rows[${i}].${error}`) : []))
      if (errors.length > 0) return respond(400, false, 'Error de validación', errors.join('; '))
      const suppliers = [...suppliersOf(companyId)]
      const existingRows: number[] = []
      const now = new Date().toISOString()
      results.forEach((result, i) => {
        if (!('request' in result)) return
        if (suppliers.some((s) => s.taxId === result.request.taxId)) {
          existingRows.push(i)
          return
        }
        suppliers.push({
          ...result.request, id: crypto.randomUUID(), companyId, createdBy: MOCK_CREATED_BY, createdAt: now, updatedAt: now,
          version: 0, outstandingBalance: null,
        })
      })
      if (!validateOnly) store.set(companyId, suppliers)
      return respond(200, true, validateOnly ? 'Archivo comprobado' : 'Importación completada',
        { newCount: rows.length - existingRows.length, existingRows })
    }),
    http.get(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const supplier = suppliersOf(companyId).find((s) => s.id === params.id)
      return supplier ? respond(200, true, 'Proveedor obtenido', supplier) : respond(404, false, NOT_FOUND, null)
    }),
    http.put(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { version, rest, errors } = splitVersion(await request.json().catch(() => null))
      const result = validateCreateSupplier(rest)
      if ('errors' in result) return respond(400, false, 'Error de validación', [...result.errors, ...errors].join('; '))
      if (errors.length > 0) return respond(400, false, 'Error de validación', errors.join('; '))

      const suppliers = suppliersOf(companyId)
      const current = suppliers.find((s) => s.id === params.id)
      if (!current) return respond(404, false, NOT_FOUND, null)
      const { taxId } = result.request
      const duplicated = taxId !== undefined && suppliers.some((s) => s !== current && s.taxId === taxId)
      if (version !== current.version || duplicated) return maskedConflict()
      // Reemplazo completo: de lo anterior solo queda lo que no es editable.
      const updated: SupplierDetail = {
        ...result.request, id: current.id, companyId, createdBy: current.createdBy, createdAt: current.createdAt,
        updatedAt: new Date().toISOString(), version: current.version + 1, outstandingBalance: current.outstandingBalance,
      }
      store.set(companyId, suppliers.map((s) => (s === current ? updated : s)))
      return respond(200, true, 'Proveedor actualizado correctamente', updated)
    }),
  ]
}
