import { HttpResponse } from 'msw'
import { isIsoDate } from '@/shared/lib/businessDate'

/** Common utilities of the simulated backends: the same shape rules as the gateway. */

export const MOCK_LATENCY_MS = 400
export const NOT_FOUND = 'No se encontró el recurso solicitado'

export const respondWith = (status: number, success: boolean, message: string, data: unknown) =>
  HttpResponse.json({ success, message, data }, { status })

/** The gateway masks the reason of the 409s: version and duplicate document answer the same. */
export const maskedConflict = () =>
  respondWith(409, false, 'La operación entra en conflicto con el estado actual de los datos', null)

export function parseCompanyId(raw: unknown): number | null {
  const id = Number(raw)
  return Number.isInteger(id) && id > 0 ? id : null
}

/**
 * Preliminary checks of every request (token and company): it returns the company id or the error response.
 */
export function companyOf(request: Request, rawCompanyId: unknown): number | ReturnType<typeof respondWith> {
  if (!request.headers.get('Authorization')) return respondWith(401, false, 'No autenticado', null)
  return parseCompanyId(rawCompanyId)
    ?? respondWith(400, false, 'Error de validación', 'companyId: Debe ser un entero positivo')
}

/** Lowercase and without accents. */
export const normalizeText = (text: string) => text.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()

function intParam(errors: string[], field: string, raw: string | null, min: number, max: number, fallback: number) {
  if (raw === null || raw.trim() === '') return fallback
  const value = Number(raw)
  if (Number.isInteger(value) && value >= min && value <= max) return value
  errors.push(`${field}: Debe ser un entero entre ${min} y ${max}`)
  return fallback
}

/** Common parameters of the paginated lists; it adds to `errors` the ones that do not comply with the contract. */
export function listParams(url: URL, errors: string[]) {
  const searchText = (url.searchParams.get('q') ?? '').trim()
  if (searchText.length > 100) errors.push('q: No debe superar 100 caracteres')
  const page = intParam(errors, 'page', url.searchParams.get('page'), 0, 10_000, 0)
  const size = intParam(errors, 'size', url.searchParams.get('size'), 1, 100, 20)
  const status = url.searchParams.get('status')
  if (status !== null && status !== 'ACTIVE' && status !== 'INACTIVE') {
    errors.push('status: Valor no permitido. Valores: ACTIVE, INACTIVE')
  }
  const sort = url.searchParams.get('sort') ?? 'name,asc'
  if (sort !== 'name,asc' && sort !== 'createdAt,desc') errors.push('sort: Valor no permitido. Valores: name,asc, createdAt,desc')
  return { q: searchText, page, size, status, sort }
}

type SortableFields = { id: string; createdAt: string | null }

/** Sorts and cuts a page like the server; `nameOf` is the field `name,asc` sorts by. */
export function pageOf<T extends SortableFields, R>(
  rows: readonly T[], { page, size, sort }: { page: number; size: number; sort: string }, nameOf: (row: T) => string, toItem: (row: T) => R,
) {
  const sorted = [...rows].sort(sort === 'name,asc'
    ? (left, right) => nameOf(left).toLowerCase().localeCompare(nameOf(right).toLowerCase(), 'es') || left.id.localeCompare(right.id)
    : (left, right) => (right.createdAt ?? '').localeCompare(left.createdAt ?? '') || left.id.localeCompare(right.id))
  return {
    items: sorted.slice(page * size, (page + 1) * size).map(toItem),
    page, size, totalElements: rows.length, totalPages: Math.ceil(rows.length / size),
  }
}

/** Separates `version` from the rest of the `PUT`'s body, which is validated like the creation. */
export function splitVersion(raw: unknown): { version: number; rest: unknown; errors: string[] } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { version: -1, rest: raw, errors: [] }
  const { version, ...rest } = raw as Record<string, unknown>
  if (version === undefined || version === null) return { version: -1, rest, errors: ['version: Es obligatorio'] }
  if (typeof version !== 'number' || !Number.isInteger(version) || version < 0) {
    return { version: -1, rest, errors: ['version: Debe ser un número entero'] }
  }
  return { version, rest, errors: [] }
}

/** Valid fictitious RNC: prefix 9 (it does not clash with the tests' documents) and its check digit. */
export function seedRnc(index: number): string {
  const base = `9${String(index).padStart(7, '0')}`
  const sum = [7, 9, 8, 6, 5, 4, 3, 2].reduce((total, weight, index) => total + weight * Number(base[index]), 0)
  const remainder = sum % 11
  return `${base}${remainder === 0 ? 2 : remainder === 1 ? 1 : 11 - remainder}`
}

// === Parameters of the document lists (purchases, invoices) ===

export function enumParam<T extends string>(url: URL, name: string, values: readonly T[], errors: string[]): T | undefined {
  const raw = url.searchParams.get(name)
  const value = values.find((value) => value === raw)
  if (raw !== null && value === undefined) errors.push(`${name}: Valor no permitido. Valores: ${values.join(', ')}`)
  return value
}

export function queryInt(url: URL, name: string, min: number, max: number, fallback: number, errors: string[]): number {
  const raw = url.searchParams.get(name)
  if (raw === null || raw === '') return fallback
  const value = Number(raw)
  if (Number.isInteger(value) && value >= min && value <= max) return value
  errors.push(`${name}: Debe ser un entero entre ${min} y ${max}`)
  return fallback
}

export function dateParam(url: URL, name: string, errors: string[]): string | undefined {
  const raw = url.searchParams.get(name)
  if (raw === null || raw === '') return undefined
  if (!isIsoDate(raw)) errors.push(`${name}: Debe ser una fecha AAAA-MM-DD`)
  return raw
}
