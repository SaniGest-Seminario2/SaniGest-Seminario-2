import { HttpResponse } from 'msw'
import { isIsoDate } from '@/shared/hooks/useListQueryParams'

/** Utilidades comunes de los backends simulados: las mismas reglas de forma que el gateway. */

export const MOCK_LATENCY_MS = 400
export const NOT_FOUND = 'No se encontró el recurso solicitado'

export const respond = (status: number, success: boolean, message: string, data: unknown) =>
  HttpResponse.json({ success, message, data }, { status })

/** El gateway enmascara el motivo de los 409: versión y documento duplicado responden igual. */
export const maskedConflict = () =>
  respond(409, false, 'La operación entra en conflicto con el estado actual de los datos', null)

export function parseCompanyId(raw: unknown): number | null {
  const id = Number(raw)
  return Number.isInteger(id) && id > 0 ? id : null
}

/**
 * Comprobaciones previas de toda petición (token y empresa): devuelve el id de empresa o la respuesta de error.
 */
export function companyOf(request: Request, rawCompanyId: unknown): number | ReturnType<typeof respond> {
  if (!request.headers.get('Authorization')) return respond(401, false, 'No autenticado', null)
  return parseCompanyId(rawCompanyId)
    ?? respond(400, false, 'Error de validación', 'companyId: Debe ser un entero positivo')
}

/** Minúsculas y sin acentos. */
export const fold = (text: string) => text.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase()

function intParam(errors: string[], field: string, raw: string | null, min: number, max: number, fallback: number) {
  if (raw === null || raw.trim() === '') return fallback
  const value = Number(raw)
  if (Number.isInteger(value) && value >= min && value <= max) return value
  errors.push(`${field}: Debe ser un entero entre ${min} y ${max}`)
  return fallback
}

/** Parámetros comunes de los listados paginados; agrega a `errors` los que no cumplen el contrato. */
export function listParams(url: URL, errors: string[]) {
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
  return { q, page, size, status, sort }
}

type Sortable = { id: string; createdAt: string | null }

/** Ordena y corta una página como el servidor; `nameOf` es el campo por el que ordena `name,asc`. */
export function pageOf<T extends Sortable, R>(
  rows: readonly T[], { page, size, sort }: { page: number; size: number; sort: string }, nameOf: (row: T) => string, toItem: (row: T) => R,
) {
  const sorted = [...rows].sort(sort === 'name,asc'
    ? (a, b) => nameOf(a).toLowerCase().localeCompare(nameOf(b).toLowerCase(), 'es') || a.id.localeCompare(b.id)
    : (a, b) => (b.createdAt ?? '').localeCompare(a.createdAt ?? '') || a.id.localeCompare(b.id))
  return {
    items: sorted.slice(page * size, (page + 1) * size).map(toItem),
    page, size, totalElements: rows.length, totalPages: Math.ceil(rows.length / size),
  }
}

/** Separa `version` del resto del cuerpo del `PUT`, que se valida como el alta. */
export function splitVersion(raw: unknown): { version: number; rest: unknown; errors: string[] } {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) return { version: -1, rest: raw, errors: [] }
  const { version, ...rest } = raw as Record<string, unknown>
  if (version === undefined || version === null) return { version: -1, rest, errors: ['version: Es obligatorio'] }
  if (typeof version !== 'number' || !Number.isInteger(version) || version < 0) {
    return { version: -1, rest, errors: ['version: Debe ser un número entero'] }
  }
  return { version, rest, errors: [] }
}

/** RNC ficticio válido: prefijo 9 (no choca con los documentos de los tests) y su dígito verificador. */
export function seedRnc(index: number): string {
  const base = `9${String(index).padStart(7, '0')}`
  const sum = [7, 9, 8, 6, 5, 4, 3, 2].reduce((total, weight, i) => total + weight * Number(base[i]), 0)
  const remainder = sum % 11
  return `${base}${remainder === 0 ? 2 : remainder === 1 ? 1 : 11 - remainder}`
}

// === Parámetros de los listados de documentos (compras, facturas) ===

export function enumParam<T extends string>(url: URL, name: string, values: readonly T[], errors: string[]): T | undefined {
  const raw = url.searchParams.get(name)
  const value = values.find((v) => v === raw)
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
