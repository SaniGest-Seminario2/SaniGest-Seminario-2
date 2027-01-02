import { delay, http } from 'msw'
import { CUSTOMER_FORM_DEFAULTS, customerSchema, type CustomerFormInput } from '@/schemas/customers'
import type { CustomerDetail, CustomerListItem, CustomersSummary } from '@/types/customers'
import { apiBaseUrl } from '@/shared/config/env'
import {
  companyOf, listParams, maskedConflict, MOCK_LATENCY_MS, NOT_FOUND, pageOf, respondWith, seedRnc, splitVersion,
} from './mockSupport'

/**
 * Simulated customer backend for the tests (MSW in Node) and, with VITE_MOCK_CUSTOMERS or VITE_MOCK_INVOICES, in the
 * browser. List and record follow the official contract (`q`, `status`, `sort`,
 * `outstandingBalance: null`); summary, edit and `version` follow the proposed one (docs/api/customers-list.md),
 * which the backend does not have yet. It stores the full detail of each customer; the list and the summary are
 * derived from it.
 *
 * The creation is not simulated: `POST /customers` already has a backend and still goes to the real one. That is why
 * a customer created there does not exist here and their simulated record answers 404.
 */

const MOCK_CREATED_BY = '00000000-0000-4000-8000-00000000500a'
const TEXT = [
  'fullName', 'taxId', 'primaryPhone', 'email', 'secondaryPhone', 'address', 'province', 'municipality', 'country', 'notes',
] as const
const ENUMS = ['customerType', 'fiscalReceiptType', 'paymentTerm', 'category', 'status'] as const
const ALLOWED = new Set<string>([...TEXT, ...ENUMS])

type EditableCustomer = Pick<CustomerDetail, (typeof TEXT)[number] | (typeof ENUMS)[number]>

const store = new Map<number, CustomerDetail[]>()

export const CUSTOMERS_SEED_EXTRA = 25
const SEED_BASE_TIME = Date.UTC(2026, 0, 5, 14)
const DAY_MS = 86_400_000

const EMPTY_CUSTOMER: EditableCustomer = {
  customerType: 'INDIVIDUAL', fullName: '', taxId: null, primaryPhone: null, email: null, secondaryPhone: null,
  address: null, province: null, municipality: null, country: 'DO', fiscalReceiptType: 'FINAL_CONSUMER',
  paymentTerm: 'CASH', category: 'REGULAR', status: 'ACTIVE', notes: null,
}

/** The mockup's 3 rows (data/ejemplos.js): the first two on credit, as in clientes.js. */
const MOCKUP_ROWS: ReadonlyArray<Partial<EditableCustomer>> = [
  {
    fullName: 'Sarai Rodríguez', primaryPhone: '(809) 555-0182', email: 'sarai@example.com', paymentTerm: 'CREDIT',
    address: 'Calle El Sol 45, Centro', province: 'Santiago', municipality: 'Santiago de los Caballeros',
  },
  { fullName: 'Joan Manuel Vásquez', primaryPhone: '(829) 555-0147', email: 'joan@example.com', paymentTerm: 'CREDIT' },
  // Without a national ID: as a final consumer they do not need it (invoicing does not allow them tax credit).
  { fullName: 'Ángel Manuel Francis Santana', primaryPhone: '(849) 555-0129', email: 'angel@example.com', taxId: null },
]
const SEED_PEOPLE = ['Ana Pérez', 'José Rodríguez', 'Carmen Báez', 'Luis Peña', 'Rosa Tavárez']
const SEED_FIRMS = ['Colmado', 'Farmacia', 'Constructora', 'Cafetería', 'Transporte']

/** Sample data of a company: always the same, so that the tests and the screenshots are reproducible. */
function seedStore(companyId: number): CustomerDetail[] {
  const createRecord = (index: number, row: Partial<EditableCustomer>): CustomerDetail => {
    const at = new Date(SEED_BASE_TIME + index * DAY_MS).toISOString()
    return {
      ...EMPTY_CUSTOMER, taxId: seedRnc(index), ...row,
      id: `00000000-0000-4000-9000-${String(companyId).padStart(4, '0')}${String(index).padStart(8, '0')}`,
      companyId, createdBy: MOCK_CREATED_BY, createdAt: at, updatedAt: at, version: 0,
    }
  }
  const rows = MOCKUP_ROWS.map((row, index) => createRecord(index, row))
  for (let n = 0; n < CUSTOMERS_SEED_EXTRA; n++) {
    const isFirm = n % 2 === 1
    rows.push(createRecord(MOCKUP_ROWS.length + n, {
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
    rows = seedStore(companyId)
    store.set(companyId, rows)
  }
  return rows
}

/** For other mocks (invoices): the customer of the simulated data with that id, if it exists. */
export function findMockCustomer(companyId: number, id: string): Pick<CustomerDetail, 'fullName' | 'taxId' | 'status' | 'email' | 'category'> | null {
  const customer = customersOf(companyId).find((customer) => customer.id === id)
  return customer ? { fullName: customer.fullName, taxId: customer.taxId, status: customer.status, email: customer.email, category: customer.category } : null
}

/** To import balances: the customers the rows are compared with. */
export const mockCustomers = (companyId: number) => customersOf(companyId).map(({ id, fullName, taxId }) => ({ id, name: fullName, taxId: taxId ?? null }))

/** Empties the memory (between tests). */
export function resetCustomersMock(): void {
  store.clear()
}

/**
 * Like `CustomerSpecifications`: ignoring case but **with** accents ("angel" does not find "Ángel") in name, email
 * and phone number; if it is only digits (without dashes or spaces), also in the document and in the phone number.
 */
function matchesCustomer(customerDetail: CustomerDetail, searchText: string): boolean {
  const text = searchText.toLowerCase()
  if ([customerDetail.fullName, customerDetail.primaryPhone, customerDetail.email].some((value) => value != null && value.toLowerCase().includes(text))) return true
  const digits = text.replace(/[-\s]/g, '')
  return /^[0-9]+$/.test(digits) && [customerDetail.taxId, customerDetail.primaryPhone].some((value) => value != null && value.includes(digits))
}

/** `outstandingBalance` always `null`, like customer-service until accounts receivable exists. */
const toListItem = (customerDetail: CustomerDetail): CustomerListItem => ({
  id: customerDetail.id, customerType: customerDetail.customerType, fullName: customerDetail.fullName, taxId: customerDetail.taxId, primaryPhone: customerDetail.primaryPhone,
  paymentTerm: customerDetail.paymentTerm, status: customerDetail.status, outstandingBalance: null,
})

/** Without balances: they come from accounts receivable. */
function summaryOf(rows: readonly CustomerDetail[]): CustomersSummary {
  return {
    totalCustomers: rows.length,
    activeCustomers: rows.filter((row) => row.status === 'ACTIVE').length,
    customersWithBalance: 0,
    outstandingBalance: '0.00',
  }
}

/**
 * Validates with the same schema as the form plus the contract's shape rules. It returns the errors as
 * `field: message` (one per field) or the complete editable fields, with null in the optional ones that were not
 * sent.
 */
export function validateCustomer(raw: unknown): { errors: string[] } | { values: EditableCustomer } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { errors: ['body: Debe ser un objeto JSON'] }
  const body = raw as Record<string, unknown>
  const errors = new Map<string, string>()
  for (const key of Object.keys(body)) if (!ALLOWED.has(key)) errors.set(key, 'campo no permitido')
  for (const key of ALLOWED) {
    if (body[key] !== undefined && typeof body[key] !== 'string') errors.set(key, 'Debe ser texto')
  }
  const textOf = (key: string, fallback = '') => (typeof body[key] === 'string' ? body[key] : fallback)
  const input = Object.fromEntries([
    ...TEXT.map((key) => [key, textOf(key)]),
    // The enumerated ones that are not sent take the creation's default value; the customer type is required.
    ...ENUMS.map((key) => [key, textOf(key, key === 'customerType' ? '' : CUSTOMER_FORM_DEFAULTS[key])]),
  ]) as CustomerFormInput
  const parsed = customerSchema.safeParse(input)
  if (!parsed.success) {
    for (const issue of parsed.error.issues) {
      const field = String(issue.path[0])
      if (!errors.has(field)) errors.set(field, issue.message)
    }
  }
  if (errors.size > 0 || !parsed.success) return { errors: [...errors].map(([field, message]) => `${field}: ${message}`) }
  const customer = parsed.data
  return {
    values: {
      customerType: customer.customerType, fullName: customer.fullName, fiscalReceiptType: customer.fiscalReceiptType,
      paymentTerm: customer.paymentTerm, category: customer.category, status: customer.status,
      taxId: customer.taxId.replace(/[-\s]/g, '') || null, email: customer.email.toLowerCase() || null,
      primaryPhone: customer.primaryPhone || null, secondaryPhone: customer.secondaryPhone || null, address: customer.address || null,
      province: customer.province || null, municipality: customer.municipality || null, country: customer.country || CUSTOMER_FORM_DEFAULTS.country, notes: customer.notes || null,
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
      if (errors.length > 0) return respondWith(400, false, 'Error de validación', errors.join('; '))
      const matching = customersOf(companyId)
        .filter((customer) => (!query.status || customer.status === query.status) && (!query.q || matchesCustomer(customer, query.q)))
      return respondWith(200, true, 'Clientes obtenidos', pageOf(matching, query, (customer) => customer.fullName, toListItem))
    }),
    // Before `/:id`: the first matching handler wins.
    http.get(`${collection}/summary`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      return respondWith(200, true, 'Resumen obtenido', summaryOf(customersOf(companyId)))
    }),
    http.get(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const customer = customersOf(companyId).find((customer) => customer.id === params.id)
      return customer ? respondWith(200, true, 'Cliente obtenido', customer) : respondWith(404, false, NOT_FOUND, null)
    }),
    http.put(`${collection}/:id`, async ({ params, request }) => {
      await delay(latencyMs)
      const companyId = companyOf(request, params.companyId)
      if (typeof companyId !== 'number') return companyId
      const { version, rest, errors } = splitVersion(await request.json().catch(() => null))
      const result = validateCustomer(rest)
      if ('errors' in result) return respondWith(400, false, 'Error de validación', [...result.errors, ...errors].join('; '))
      if (errors.length > 0) return respondWith(400, false, 'Error de validación', errors.join('; '))

      const customers = customersOf(companyId)
      const current = customers.find((customer) => customer.id === params.id)
      if (!current) return respondWith(404, false, NOT_FOUND, null)
      const { taxId } = result.values
      const duplicated = taxId !== null && customers.some((customer) => customer !== current && customer.taxId === taxId)
      if (version !== current.version || duplicated) return maskedConflict()
      const updated: CustomerDetail = {
        ...current, ...result.values, updatedAt: new Date().toISOString(), version: current.version + 1,
      }
      store.set(companyId, customers.map((customer) => (customer === current ? updated : customer)))
      return respondWith(200, true, 'Cliente actualizado correctamente', updated)
    }),
  ]
}
