import { delay, http } from 'msw'
import { CUSTOMER_FORM_DEFAULTS, customerSchema, type CustomerFormInput } from '@/features/customers/model/schemas'
import type { CustomerDetail, CustomerListItem, CustomersSummary } from '@/features/customers/model/types'
import { apiBaseUrl } from '@/shared/config/env'
import {
  companyOf, listParams, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, pageOf, respond, seedRnc, splitVersion,
} from './support'

/**
 * Backend simulado de clientes para los tests (MSW en Node) y, con VITE_MOCK_CUSTOMERS o VITE_MOCK_INVOICES, en el
 * navegador. Listado y ficha siguen el contrato oficial (docs/invoice-api.md del backend: `q`, `status`, `sort`,
 * `outstandingBalance: null`); resumen, edición y `version` siguen el propuesto (docs/api/customers-list.md), que el
 * backend aún no tiene. Guarda el detalle completo de cada cliente; el listado y el resumen se derivan de él.
 *
 * El alta no se simula: `POST /customers` ya tiene backend y sigue yendo al real. Por eso un cliente creado allí no
 * existe aquí y su ficha simulada responde 404.
 */

const MOCK_CREATED_BY = '00000000-0000-4000-8000-00000000500a'
const TEXT = [
  'fullName', 'taxId', 'primaryPhone', 'email', 'secondaryPhone', 'address', 'province', 'municipality', 'country', 'notes',
] as const
const ENUMS = ['customerType', 'fiscalReceiptType', 'paymentTerm', 'category', 'status'] as const
const ALLOWED = new Set<string>([...TEXT, ...ENUMS])

type Editable = Pick<CustomerDetail, (typeof TEXT)[number] | (typeof ENUMS)[number]>

const store = new Map<number, CustomerDetail[]>()

export const CUSTOMERS_SEED_EXTRA = 25
const SEED_BASE_TIME = Date.UTC(2026, 0, 5, 14)
const DAY_MS = 86_400_000

const EMPTY_CUSTOMER: Editable = {
  customerType: 'INDIVIDUAL', fullName: '', taxId: null, primaryPhone: null, email: null, secondaryPhone: null,
  address: null, province: null, municipality: null, country: 'República Dominicana', fiscalReceiptType: 'FINAL_CONSUMER',
  paymentTerm: 'CASH', category: 'REGULAR', status: 'ACTIVE', notes: null,
}

/** Las 3 filas de la maqueta (data/ejemplos.js): las dos primeras a crédito, como en clientes.js. */
const MOCKUP_ROWS: ReadonlyArray<Partial<Editable>> = [
  {
    fullName: 'Sarai Rodríguez', primaryPhone: '(809) 555-0182', email: 'sarai@example.com', paymentTerm: 'CREDIT',
    address: 'Calle El Sol 45, Centro', province: 'Santiago', municipality: 'Santiago de los Caballeros',
  },
  { fullName: 'Joan Manuel Vásquez', primaryPhone: '(829) 555-0147', email: 'joan@example.com', paymentTerm: 'CREDIT' },
  // Sin cédula: como consumidor final no la necesita (facturación no le permite crédito fiscal).
  { fullName: 'Ángel Manuel Francis Santana', primaryPhone: '(849) 555-0129', email: 'angel@example.com', taxId: null },
]
const SEED_PEOPLE = ['Ana Pérez', 'José Rodríguez', 'Carmen Báez', 'Luis Peña', 'Rosa Tavárez']
const SEED_FIRMS = ['Colmado', 'Farmacia', 'Constructora', 'Cafetería', 'Transporte']

/** Datos de ejemplo de una empresa: siempre los mismos, para que los tests y las capturas sean reproducibles. */
function seed(companyId: number): CustomerDetail[] {
  // Saldo `null`: no hay Cuentas por cobrar (tampoco en el backend).
  const make = (i: number, row: Partial<Editable>): CustomerDetail => {
    const at = new Date(SEED_BASE_TIME + i * DAY_MS).toISOString()
    return {
      ...EMPTY_CUSTOMER, taxId: seedRnc(i), ...row,
      id: `00000000-0000-4000-9000-${String(companyId).padStart(4, '0')}${String(i).padStart(8, '0')}`,
      companyId, createdBy: MOCK_CREATED_BY, createdAt: at, updatedAt: at, version: 0, outstandingBalance: null,
    }
  }
  const rows = MOCKUP_ROWS.map((row, i) => make(i, row))
  for (let n = 0; n < CUSTOMERS_SEED_EXTRA; n++) {
    const isFirm = n % 2 === 1
    rows.push(make(MOCKUP_ROWS.length + n, {
      customerType: isFirm ? 'LEGAL_ENTITY' : 'INDIVIDUAL',
      fullName: `${(isFirm ? SEED_FIRMS : SEED_PEOPLE)[n % 5]} ${n + 1}`,
      primaryPhone: n % 5 === 4 ? null : `(809) 555-${String(3000 + n * 37).padStart(4, '0')}`,
      fiscalReceiptType: isFirm ? 'TAX_CREDIT' : 'FINAL_CONSUMER',
      status: n % 6 === 5 ? 'INACTIVE' : 'ACTIVE',
    }))
  }
  return rows
}

function customersOf(companyId: number): CustomerDetail[] {
  let rows = store.get(companyId)
  if (!rows) {
    rows = seed(companyId)
    store.set(companyId, rows)
  }
  return rows
}

/** Para otros mocks (facturas): el cliente de los datos simulados con ese id, si existe. */
export function findMockCustomer(companyId: number, id: string): Pick<CustomerDetail, 'fullName' | 'taxId' | 'status' | 'email'> | null {
  const customer = customersOf(companyId).find((c) => c.id === id)
  return customer ? { fullName: customer.fullName, taxId: customer.taxId, status: customer.status, email: customer.email } : null
}

/** Para importar saldos: los clientes con los que se comparan las filas. */
export const mockCustomers = (companyId: number) => customersOf(companyId).map(({ id, fullName, taxId }) => ({ id, name: fullName, taxId: taxId ?? null }))

/** Vacía la memoria (entre tests). */
export function resetCustomersMock(): void {
  store.clear()
}

/**
 * Como `CustomerSpecifications`: sin mayúsculas pero **con** acentos ("angel" no encuentra "Ángel") en nombre, correo
 * y teléfono; si son solo dígitos (sin guiones ni espacios), también en el documento y en el teléfono.
 */
function matchesCustomer(c: CustomerDetail, q: string): boolean {
  const text = q.toLowerCase()
  if ([c.fullName, c.primaryPhone, c.email].some((v) => v != null && v.toLowerCase().includes(text))) return true
  const digits = text.replace(/[-\s]/g, '')
  return /^[0-9]+$/.test(digits) && [c.taxId, c.primaryPhone].some((v) => v != null && v.includes(digits))
}

/** `outstandingBalance` siempre `null`, como customer-service hasta que exista Cuentas por cobrar. */
const toListItem = (c: CustomerDetail): CustomerListItem => ({
  id: c.id, customerType: c.customerType, fullName: c.fullName, taxId: c.taxId, primaryPhone: c.primaryPhone,
  paymentTerm: c.paymentTerm, status: c.status, outstandingBalance: null,
})

/** Suma en centavos enteros, sin pasar los montos por decimales binarios. */
function summaryOf(rows: readonly CustomerDetail[]): CustomersSummary {
  const cents = rows.map((c) => BigInt((c.outstandingBalance ?? '0.00').replace('.', '')))
  const total = cents.reduce((sum, value) => sum + value, 0n).toString().padStart(3, '0')
  return {
    totalCustomers: rows.length,
    activeCustomers: rows.filter((c) => c.status === 'ACTIVE').length,
    customersWithBalance: cents.filter((value) => value > 0n).length,
    outstandingBalance: `${total.slice(0, -2)}.${total.slice(-2)}`,
  }
}

/**
 * Valida con el mismo esquema que el formulario más las reglas de forma del contrato. Devuelve los errores como
 * `campo: mensaje` (uno por campo) o los campos editables completos, con null en los opcionales que no se enviaron.
 */
export function validateCustomer(raw: unknown): { errors: string[] } | { values: Editable } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { errors: ['body: Debe ser un objeto JSON'] }
  const body = raw as Record<string, unknown>
  const errors = new Map<string, string>()
  for (const key of Object.keys(body)) if (!ALLOWED.has(key)) errors.set(key, 'campo no permitido')
  for (const key of ALLOWED) {
    if (body[key] !== undefined && typeof body[key] !== 'string') errors.set(key, 'Debe ser texto')
  }
  const text = (key: string, fallback = '') => (typeof body[key] === 'string' ? body[key] : fallback)
  const input = Object.fromEntries([
    ...TEXT.map((key) => [key, text(key)]),
    // Los enumerados que no se envían toman el valor por defecto del alta; el tipo de cliente es obligatorio.
    ...ENUMS.map((key) => [key, text(key, key === 'customerType' ? '' : CUSTOMER_FORM_DEFAULTS[key])]),
  ]) as CustomerFormInput
  const parsed = customerSchema.safeParse(input)
  if (!parsed.success) {
    for (const issue of parsed.error.issues) {
      const field = String(issue.path[0])
      if (!errors.has(field)) errors.set(field, issue.message)
    }
  }
  if (errors.size > 0 || !parsed.success) return { errors: [...errors].map(([field, message]) => `${field}: ${message}`) }
  const v = parsed.data
  return {
    values: {
      customerType: v.customerType, fullName: v.fullName, fiscalReceiptType: v.fiscalReceiptType,
      paymentTerm: v.paymentTerm, category: v.category, status: v.status,
      taxId: v.taxId.replace(/[-\s]/g, '') || null, email: v.email.toLowerCase() || null,
      primaryPhone: v.primaryPhone || null, secondaryPhone: v.secondaryPhone || null, address: v.address || null,
      province: v.province || null, municipality: v.municipality || null, country: v.country || null, notes: v.notes || null,
    },
  }
}

export function createCustomersHandlers({ latencyMs = MOCK_LATENCY_MS }: { latencyMs?: number } = {}) {
  const collection = `${apiBaseUrl}/companies/:companyId/customers`
  return [
    http.get(collection, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const errors: string[] = []
      const query = listParams(new URL(request.url), errors)
      if (errors.length > 0) return respond(400, false, 'Error de validación', errors.join('; '))
      const matching = customersOf(companyId)
        .filter((c) => (!query.status || c.status === query.status) && (!query.q || matchesCustomer(c, query.q)))
      return respond(200, true, 'Clientes obtenidos', pageOf(matching, query, (c) => c.fullName, toListItem))
    }),
    // Antes que `/:id`: gana el primer handler que coincide.
    http.get(`${collection}/summary`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      return respond(200, true, 'Resumen obtenido', summaryOf(customersOf(companyId)))
    }),
    http.get(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const customer = customersOf(companyId).find((c) => c.id === params.id)
      return customer ? respond(200, true, 'Cliente obtenido', customer) : respond(404, false, NOT_FOUND, null)
    }),
    http.put(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { version, rest, errors } = splitVersion(await request.json().catch(() => null))
      const result = validateCustomer(rest)
      if ('errors' in result) return respond(400, false, 'Error de validación', [...result.errors, ...errors].join('; '))
      if (errors.length > 0) return respond(400, false, 'Error de validación', errors.join('; '))

      const customers = customersOf(companyId)
      const current = customers.find((c) => c.id === params.id)
      if (!current) return respond(404, false, NOT_FOUND, null)
      const { taxId } = result.values
      const duplicated = taxId !== null && customers.some((c) => c !== current && c.taxId === taxId)
      if (version !== current.version || duplicated) return maskedConflict()
      const updated: CustomerDetail = {
        ...current, ...result.values, updatedAt: new Date().toISOString(), version: current.version + 1,
      }
      store.set(companyId, customers.map((c) => (c === current ? updated : c)))
      return respond(200, true, 'Cliente actualizado correctamente', updated)
    }),
  ]
}
