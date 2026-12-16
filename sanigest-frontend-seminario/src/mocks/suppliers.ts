import { delay, http, HttpResponse } from 'msw'
import { supplierFieldsSchema, type SupplierFormInput } from '@/features/suppliers/model/schemas'
import {
  SUPPLIER_CATEGORIES, SUPPLIER_CATEGORY_LABELS, type CreateSupplierRequest, type SupplierBody, type SupplierListItem,
} from '@/features/suppliers/model/types'
import { apiBaseUrl } from '@/shared/config/env'

/**
 * Backend simulado de proveedores para los tests (MSW en Node), fiel al contrato de docs/api/suppliers.md que
 * implementa purchasing-service. Valida con el mismo esquema
 * que el formulario y agrega las reglas propias del contrato (tipos, plazo prohibido con Contado). El GET busca,
 * filtra, ordena y pagina como el servidor sobre la misma memoria que el POST. Cada empresa arranca con datos de
 * ejemplo deterministas (las 3 filas de la maqueta y {@link SEED_EXTRA} más), sin `Math.random`.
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

/** El saldo no es de purchasing (lo dará Cuentas por pagar); el mock lo guarda aparte para probar la columna. */
type MockSupplier = SupplierBody & { outstandingBalance: string | null }

type SeedRow = { name: string; contactName: string | null; phone: string | null; outstandingBalance: string | null }

const store = new Map<number, MockSupplier[]>()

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
function seed(companyId: number): MockSupplier[] {
  const make = (i: number, row: SeedRow, active: boolean): MockSupplier => {
    const at = new Date(SEED_BASE_TIME + i * DAY_MS).toISOString()
    return {
      id: `00000000-0000-4000-8000-${String(companyId).padStart(4, '0')}${String(i).padStart(8, '0')}`,
      companyId, createdBy: MOCK_CREATED_BY, createdAt: at, updatedAt: at,
      name: row.name, supplyType: 'BOTH', paymentTerm: 'CASH', status: active ? 'ACTIVE' : 'INACTIVE',
      category: SUPPLIER_CATEGORIES[i % SUPPLIER_CATEGORIES.length],
      // RNC ficticios de 9 dígitos con prefijo 9: no chocan con los documentos de los tests de alta.
      taxId: `9${String(10_000_000 + i).slice(1).padStart(8, '0')}`,
      ...(row.contactName ? { contactName: row.contactName } : {}),
      ...(row.phone ? { phone: row.phone } : {}),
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

function suppliersOf(companyId: number): MockSupplier[] {
  let rows = store.get(companyId)
  if (!rows) {
    rows = seed(companyId)
    store.set(companyId, rows)
  }
  return rows
}

/** Minúsculas y sin acentos, como la búsqueda por categoría del servidor. */
const fold = (text: string) => text.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()

/** Misma semántica que `SupplierSpecifications` de purchasing-service. */
export function matchesSupplier(s: MockSupplier, q: string): boolean {
  const text = q.toLowerCase()
  if ([s.name, s.contactName, s.phone].some((v) => v != null && v.toLowerCase().includes(text))) return true
  const digits = q.replace(/[-\s]/g, '')
  if (/^[0-9]+$/.test(digits) && s.taxId?.includes(digits)) return true
  return s.category != null && fold(SUPPLIER_CATEGORY_LABELS[s.category]).includes(fold(q))
}

const toListItem = (s: MockSupplier): SupplierListItem => ({
  id: s.id, name: s.name, taxId: s.taxId ?? null, contactName: s.contactName ?? null, phone: s.phone ?? null,
  category: s.category ?? null, paymentTerm: s.paymentTerm ?? 'CASH', status: s.status ?? 'ACTIVE',
  outstandingBalance: s.outstandingBalance,
})

function intParam(errors: string[], field: string, raw: string | null, min: number, max: number, fallback: number) {
  if (raw === null || raw.trim() === '') return fallback
  const value = Number(raw)
  if (Number.isInteger(value) && value >= min && value <= max) return value
  errors.push(`${field}: Debe ser un entero entre ${min} y ${max}`)
  return fallback
}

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
    http.get(`${apiBaseUrl}/companies/:companyId/suppliers`, async ({ params, request }) => {
      await delay(latencyMs)
      if (!request.headers.get('Authorization')) return respond(401, false, 'No autenticado', null)
      const companyId = parseCompanyId(params.companyId)
      const url = new URL(request.url)
      const errors: string[] = []
      if (companyId === null) errors.push('companyId: Debe ser un entero positivo')
      const q = (url.searchParams.get('q') ?? '').trim()
      if (q.length > 100) errors.push('q: No debe superar 100 caracteres')
      const page = intParam(errors, 'page', url.searchParams.get('page'), 0, 10_000, 0)
      const size = intParam(errors, 'size', url.searchParams.get('size'), 1, 100, 20)
      const status = url.searchParams.get('status')
      if (status !== null && status !== 'ACTIVE' && status !== 'INACTIVE') {
        errors.push('status: Valor no permitido. Valores: ACTIVE, INACTIVE')
      }
      const sort = url.searchParams.get('sort') ?? 'name,asc'
      if (sort !== 'name,asc' && sort !== 'createdAt,desc') errors.push('sort: Valor no permitido. Valores: name,asc, createdAt,desc')
      if (errors.length > 0 || companyId === null) return respond(400, false, 'Error de validación', errors.join('; '))

      const matching = suppliersOf(companyId)
        .filter((s) => (!status || s.status === status) && (!q || matchesSupplier(s, q)))
        .sort(sort === 'name,asc'
          ? (a, b) => a.name.toLowerCase().localeCompare(b.name.toLowerCase(), 'es') || a.id.localeCompare(b.id)
          : (a, b) => (b.createdAt ?? '').localeCompare(a.createdAt ?? '') || a.id.localeCompare(b.id))
      const items = matching.slice(page * size, (page + 1) * size).map(toListItem)
      return respond(200, true, 'Proveedores obtenidos', {
        items, page, size, totalElements: matching.length, totalPages: Math.ceil(matching.length / size),
      })
    }),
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

      const suppliers = suppliersOf(companyId)
      const { taxId } = result.request
      if (taxId && suppliers.some((s) => s.taxId === taxId)) {
        return respond(409, false, 'Ya existe un proveedor con ese documento en la empresa', null)
      }
      const now = new Date().toISOString()
      const created: SupplierBody = {
        ...result.request, id: crypto.randomUUID(), companyId, createdBy: MOCK_CREATED_BY, createdAt: now, updatedAt: now,
      }
      // El alta no tiene saldo: la respuesta sigue siendo el `SupplierBody` del contrato.
      store.set(companyId, [...suppliers, { ...created, outstandingBalance: null }])
      return respond(201, true, 'Proveedor registrado correctamente', created)
    }),
  ]
}
