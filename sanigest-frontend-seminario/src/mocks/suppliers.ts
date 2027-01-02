import { delay, http } from 'msw'
import { supplierFieldsSchema, type SupplierFormInput } from '@/schemas/suppliers'
import {
  SUPPLIER_CATEGORIES, SUPPLIER_CATEGORY_LABELS, type CreateSupplierRequest, type SupplierBody,
  type SupplierDetail, type SupplierListItem,
} from '@/types/suppliers'
import { apiBaseUrl } from '@/shared/config/env'
import { CREDIT_CONTACT_REQUIRED } from '@/shared/forms/fieldSchemas'
import {
  companyOf, normalizeText, listParams, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, pageOf, respondWith, seedRnc, splitVersion,
} from './mockSupport'

/**
 * Simulated supplier backend, faithful to the contract of docs/api/suppliers.md: for the tests (MSW in Node) and, with
 * VITE_MOCK_SUPPLIERS, in the browser. It validates with the same schema as the form and adds the contract's own rules
 * (types, term forbidden with Contado). It stores the full detail of each supplier; the list is derived from it. Each
 * company starts with deterministic sample data (the mockup's 3 rows and {@link SEED_EXTRA} more), without
 * `Math.random`.
 */

/** Fictitious user who appears as the author of the simulated creations. */
export const MOCK_CREATED_BY = '00000000-0000-4000-8000-00000000500a'

const CREDIT_TERM_REQUIRED = 'Es obligatorio cuando la condición de pago es a crédito'
const CREDIT_TERM_FORBIDDEN = 'No aplica cuando la condición de pago es de contado'
const ALLOWED = new Set<string>([
  'name', 'taxId', 'contactName', 'phone', 'email', 'address', 'supplyType', 'category', 'paymentTerm',
  'creditTermDays', 'status', 'notes',
])
const TEXT = ['name', 'taxId', 'contactName', 'phone', 'email', 'address', 'notes'] as const
const ENUMS = ['supplyType', 'category', 'paymentTerm', 'status'] as const

/** The optional fields without a value come as `null` in the responses. */
const NO_OPTIONALS = {
  taxId: null, contactName: null, phone: null, email: null, address: null, category: null, creditTermDays: null, notes: null,
}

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

/** Sample data of a company: always the same, so that the tests and the screenshots are reproducible. */
function seedStore(companyId: number): SupplierDetail[] {
  const createRecord = (index: number, row: SeedRow, active: boolean): SupplierDetail => {
    const at = new Date(SEED_BASE_TIME + index * DAY_MS).toISOString()
    return {
      ...NO_OPTIONALS,
      id: `00000000-0000-4000-8000-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`,
      companyId, createdBy: MOCK_CREATED_BY, createdAt: at, updatedAt: at,
      name: row.name, supplyType: 'BOTH', paymentTerm: 'CASH', status: active ? 'ACTIVE' : 'INACTIVE',
      category: SUPPLIER_CATEGORIES[index % SUPPLIER_CATEGORIES.length],
      taxId: seedRnc(index),
      contactName: row.contactName,
      phone: row.phone,
      version: 0,
      outstandingBalance: row.outstandingBalance,
    }
  }
  const rows = MOCKUP_ROWS.map((row, index) => createRecord(index, row, true))
  for (let n = 0; n < SEED_EXTRA; n++) {
    const index = MOCKUP_ROWS.length + n
    rows.push(createRecord(index, {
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
    rows = seedStore(companyId)
    store.set(companyId, rows)
  }
  return rows
}

/** Same semantics as purchasing-service's `SupplierSpecifications`. */
export function matchesSupplier(supplierDetail: SupplierDetail, searchText: string): boolean {
  const text = searchText.toLowerCase()
  if ([supplierDetail.name, supplierDetail.contactName, supplierDetail.phone].some((value) => value != null && value.toLowerCase().includes(text))) return true
  const digits = searchText.replace(/[-\s]/g, '')
  if (/^[0-9]+$/.test(digits) && supplierDetail.taxId?.includes(digits)) return true
  return supplierDetail.category != null && normalizeText(SUPPLIER_CATEGORY_LABELS[supplierDetail.category]).includes(normalizeText(searchText))
}

const toListItem = (supplierDetail: SupplierDetail): SupplierListItem => ({
  id: supplierDetail.id, name: supplierDetail.name, taxId: supplierDetail.taxId, contactName: supplierDetail.contactName, phone: supplierDetail.phone,
  category: supplierDetail.category, paymentTerm: supplierDetail.paymentTerm, status: supplierDetail.status,
  outstandingBalance: supplierDetail.outstandingBalance,
})

/** For other mocks (purchases): the supplier of the simulated data with that id, if it exists. */
export function findMockSupplier(companyId: number, id: string): { name: string; status: string; taxId: string | null } | null {
  const supplier = suppliersOf(companyId).find((supplier) => supplier.id === id)
  return supplier ? { name: supplier.name, status: supplier.status, taxId: supplier.taxId } : null
}

/** To import balances: the suppliers the rows are compared with. */
export const mockSuppliers = (companyId: number) => suppliersOf(companyId).map(({ id, name, taxId }) => ({ id, name, taxId }))

/** Empties the memory (between tests). */
export function resetSuppliersMock(): void {
  store.clear()
}

/** Returns the errors as `field: message` (one per field), or the body already with the default values. */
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

  const textOf = (key: string, fallback = '') => (typeof body[key] === 'string' ? body[key] : fallback)
  const input: SupplierFormInput = {
    name: textOf('name'), taxId: textOf('taxId'), contactName: textOf('contactName'), phone: textOf('phone'),
    email: textOf('email'), address: textOf('address'), notes: textOf('notes'),
    supplyType: textOf('supplyType', 'BOTH') as SupplierFormInput['supplyType'],
    category: textOf('category') as SupplierFormInput['category'],
    paymentTerm: textOf('paymentTerm', 'CASH') as SupplierFormInput['paymentTerm'],
    status: textOf('status', 'ACTIVE') as SupplierFormInput['status'],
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

  const supplier = parsed.data
  const request: Required<Pick<CreateSupplierRequest, 'name' | 'supplyType' | 'paymentTerm' | 'status'>> & CreateSupplierRequest = {
    name: supplier.name, supplyType: supplier.supplyType, paymentTerm: supplier.paymentTerm, status: supplier.status,
  }
  if (supplier.taxId) request.taxId = supplier.taxId
  if (supplier.contactName) request.contactName = supplier.contactName
  if (supplier.phone) request.phone = supplier.phone
  if (supplier.email) request.email = supplier.email
  if (supplier.address) request.address = supplier.address
  if (supplier.category) request.category = supplier.category
  if (typeof days === 'number') request.creditTermDays = days as CreateSupplierRequest['creditTermDays']
  if (supplier.notes) request.notes = supplier.notes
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
      if (errors.length > 0) return respondWith(400, false, 'Error de validación', errors.join('; '))
      const matching = suppliersOf(companyId)
        .filter((supplier) => (!query.status || supplier.status === query.status) && (!query.q || matchesSupplier(supplier, query.q)))
      return respondWith(200, true, 'Proveedores obtenidos', pageOf(matching, query, (supplier) => supplier.name, toListItem))
    }),
    http.post(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId

      let body: unknown
      try {
        body = await request.json()
      } catch {
        return respondWith(400, false, 'Error de validación', 'body: El cuerpo no es JSON válido')
      }
      const result = validateCreateSupplier(body)
      if ('errors' in result) return respondWith(400, false, 'Error de validación', result.errors.join('; '))

      const suppliers = suppliersOf(companyId)
      const { taxId } = result.request
      if (taxId && suppliers.some((supplier) => supplier.taxId === taxId)) {
        return respondWith(409, false, 'Ya existe un proveedor con ese documento en la empresa', null)
      }
      const now = new Date().toISOString()
      const created: SupplierBody = {
        ...NO_OPTIONALS, ...result.request, id: crypto.randomUUID(), companyId, createdBy: MOCK_CREATED_BY, createdAt: now, updatedAt: now,
      }
      // The creation returns no version or balance: the response is still the contract's `SupplierBody`.
      store.set(companyId, [...suppliers, { ...created, version: 0, outstandingBalance: null }])
      return respondWith(201, true, 'Proveedor registrado correctamente', created)
    }),
    http.post(`${collection}/import`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { rows, validateOnly } = await request.json() as { rows: unknown[]; validateOnly?: boolean }
      const results = rows.map((row) => validateCreateSupplier(row))
      const errors = results.flatMap((row, index) => ('errors' in row ? row.errors.map((error) => `rows[${index}].${error}`) : []))
      if (errors.length > 0) return respondWith(400, false, 'Error de validación', errors.join('; '))
      const suppliers = [...suppliersOf(companyId)]
      const existingRows: number[] = []
      const now = new Date().toISOString()
      results.forEach((result, index) => {
        if (!('request' in result)) return
        if (suppliers.some((supplier) => supplier.taxId === result.request.taxId)) {
          existingRows.push(index)
          return
        }
        suppliers.push({
          ...NO_OPTIONALS, ...result.request, id: crypto.randomUUID(), companyId, createdBy: MOCK_CREATED_BY, createdAt: now, updatedAt: now,
          version: 0, outstandingBalance: null,
        })
      })
      if (!validateOnly) store.set(companyId, suppliers)
      return respondWith(200, true, validateOnly ? 'Archivo comprobado' : 'Importación completada',
        { newCount: rows.length - existingRows.length, existingRows })
    }),
    http.get(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const supplier = suppliersOf(companyId).find((supplier) => supplier.id === params.id)
      return supplier ? respondWith(200, true, 'Proveedor obtenido', supplier) : respondWith(404, false, NOT_FOUND, null)
    }),
    http.put(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { version, rest, errors } = splitVersion(await request.json().catch(() => null))
      const result = validateCreateSupplier(rest)
      if ('errors' in result) return respondWith(400, false, 'Error de validación', [...result.errors, ...errors].join('; '))
      if (errors.length > 0) return respondWith(400, false, 'Error de validación', errors.join('; '))

      const suppliers = suppliersOf(companyId)
      const current = suppliers.find((supplier) => supplier.id === params.id)
      if (!current) return respondWith(404, false, NOT_FOUND, null)
      const { taxId } = result.request
      const duplicated = taxId !== undefined && suppliers.some((supplier) => supplier !== current && supplier.taxId === taxId)
      if (version !== current.version || duplicated) return maskedConflict()
      // Full replacement: of what was there before only what is not editable stays.
      const updated: SupplierDetail = {
        ...NO_OPTIONALS, ...result.request, id: current.id, companyId, createdBy: current.createdBy, createdAt: current.createdAt,
        updatedAt: new Date().toISOString(), version: current.version + 1, outstandingBalance: current.outstandingBalance,
      }
      store.set(companyId, suppliers.map((supplier) => (supplier === current ? updated : supplier)))
      return respondWith(200, true, 'Proveedor actualizado correctamente', updated)
    }),
  ]
}
