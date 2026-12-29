import { language, translator } from '@/shared/i18n'
import serverMessages from '@/shared/i18n/es/server'

const t = translator('common')
/** Sin el tipo de cada clave: el código llega del servidor y {@link isServerCode} comprueba que exista. */
const server = translator('server') as (code: string, params: Readonly<Record<string, string>>) => string
/**
 * Capa base para interpretar las respuestas del gateway de SaniGest.
 *
 * El backend envuelve todo en {@link ApiResponse}, pero no siempre: el 400 por defecto de Spring, los 502/503/504 de un
 * proxy (sin cuerpo o con HTML) y los fallos de red llegan con otra forma. Estas funciones convierten cualquier
 * resultado en un {@link ApiError} uniforme sin lanzar nunca, para que la UI tenga un único camino de error.
 *
 * Son funciones puras: no hacen peticiones ni registran nada. Los cuerpos pueden traer datos personales (correos,
 * documentos), así que nunca se copian al mensaje salvo el detalle que el backend declara apto para el usuario.
 */

/** Envoltorio de todas las respuestas del gateway. En los errores, `data` es el detalle (string) o `null`. */
export type ApiResponse<T> = {
  success: boolean
  message: string
  data: T
  /** En los errores 400, 415 y 429: lo mismo que `data`, con el código de cada mensaje. */
  errors?: readonly ServerError[] | null
}

/** Un error del servidor. Sin código (un mensaje nuevo que falta en el catálogo) solo tiene su texto en español. */
type ServerError = {
  field: string | null
  code: string | null
  params: Readonly<Record<string, string>>
  message: string
}

/**
 * Estados no numéricos: los mismos que usa `fetchBaseQuery` de RTK Query, para que el futuro `baseQuery` pueda pasar
 * sus errores tal cual.
 */
export type ApiErrorStatus = number | 'FETCH_ERROR' | 'PARSE_ERROR' | 'TIMEOUT_ERROR'

export type ApiError = {
  status: ApiErrorStatus
  /** Mensaje apto para mostrar. */
  message: string
  /** Detalle del backend (solo 400, 415 y 429 lo traen) o `null`. */
  detail: string | null
  /** Códigos del catálogo del servidor (`resendLimit`), para distinguir un error de otro sin mirar su texto. */
  codes?: readonly string[]
  /** Errores de validación por campo (`taxId` → `Es obligatorio`); vacío salvo en 400 con formato ApiResponse. */
  fieldErrors: Record<string, string>
}

/** Página de resultados del backend; `page` en base 0. */
export type Page<T> = {
  items: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

/** Parámetros de paginación: `page` 0..10000, `size` 1..100 (el gateway rechaza otros valores con 400). */
export type PageParams = {
  page?: number
  size?: number
}

export type UnwrapResult<T> = { data: T } | { error: ApiError }

/**
 * Mensajes propios para cuando el backend no aporta uno útil: en 403/404/409/5xx su mensaje es genérico por diseño
 * (no revela si el recurso existe), y las respuestas que no son ApiResponse no traen ninguno confiable.
 */
const GENERIC_MESSAGES: Readonly<Record<string, string>> = {
  FETCH_ERROR: t('errorOffline'),
  PARSE_ERROR: t('errorUnexpected'),
  TIMEOUT_ERROR: t('errorTimeout'),
  400: t('error400'),
  401: t('error401'),
  403: t('error403'),
  404: t('error404'),
  409: t('error409'),
  415: t('error415'),
  429: t('error429'),
  502: t('errorUnavailable'),
  503: t('errorUnavailable'),
  504: t('errorTimeout'),
}

const UNEXPECTED_MESSAGE = t('errorUnexpected')

/** Estados en los que el detalle del backend es específico y apto para el usuario. */
const DETAILED_STATUSES: ReadonlySet<number> = new Set([400, 415, 429])

/** Nombre de campo válido: `taxId`, `body`, `items[0].price`, `Content-Type`. */
const FIELD_NAME = /^[A-Za-z_][\w.\-[\]]*$/

function genericMessage(status: ApiErrorStatus): string {
  return GENERIC_MESSAGES[String(status)] ?? UNEXPECTED_MESSAGE
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

/**
 * Exige `success` booleano y `message` string. No exige `data`: el contenido lo valida quien lo consume, y un 400 de
 * Spring (`{ timestamp, status, error, path }`) no debe colarse como ApiResponse.
 */
export function isApiResponse(value: unknown): value is ApiResponse<unknown> {
  return isRecord(value) && typeof value.success === 'boolean' && typeof value.message === 'string'
}

/**
 * Convierte `"campo: mensaje; campo2: mensaje"` en un mapa. Se separa solo por el primer `": "` porque el mensaje puede
 * contener `:` (`Valores: A, B`). Un segmento sin prefijo de campo válido se considera continuación del mensaje
 * anterior (un mensaje puede contener `; `). Si un campo se repite se conserva el primer mensaje, que es el que el
 * backend reportó primero.
 */
export function parseFieldErrors(detail: string | null | undefined): Record<string, string> {
  const result: Record<string, string> = {}
  if (!detail) {
    return result
  }
  let lastField: string | null = null
  let lastIsOwner = false
  for (const raw of detail.split(';')) {
    const segment = raw.trim()
    if (segment === '') {
      continue
    }
    const separator = segment.indexOf(': ')
    const field = separator > 0 ? segment.slice(0, separator).trim() : ''
    if (field !== '' && FIELD_NAME.test(field)) {
      const message = segment.slice(separator + 2).trim()
      lastField = field
      lastIsOwner = !(field in result)
      if (lastIsOwner) {
        result[field] = message
      }
    } else if (lastField !== null && lastIsOwner) {
      result[lastField] = `${result[lastField]}; ${segment}`
    }
  }
  return result
}

function serverErrors(value: unknown): ServerError[] {
  return Array.isArray(value)
    ? value.filter((e): e is ServerError => isRecord(e) && typeof e.message === 'string' && isRecord(e.params))
    : []
}

const isServerCode = (code: string | null): code is keyof typeof serverMessages =>
  code !== null && Object.hasOwn(serverMessages, code)

/** El texto de los errores en el idioma del usuario, con la forma de `data`: `"campo: mensaje; campo2: mensaje"`. */
function translated(errors: readonly ServerError[]): string {
  return errors.map(({ field, code, params, message }) =>
    `${field ? `${field}: ` : ''}${isServerCode(code) ? server(code, params) : message}`).join('; ')
}

/**
 * Normaliza cualquier respuesta de error. Con ApiResponse se respeta su mensaje y su detalle; sin él se usa un mensaje
 * genérico por estado y nunca el cuerpo (puede ser HTML de un proxy o un cuerpo de Spring con rutas internas).
 */
export function toApiError(status: ApiErrorStatus, body: unknown): ApiError {
  if (isApiResponse(body)) {
    const errors = serverErrors(body.errors)
    const text = language !== 'es' && errors.length > 0 ? translated(errors) : null
    const detail = typeof body.data === 'string' ? text ?? body.data : null
    return {
      status,
      message: detail === null ? text ?? body.message : body.message,
      detail,
      codes: errors.length > 0 ? errors.flatMap((e) => e.code ?? []) : undefined,
      fieldErrors: status === 400 ? parseFieldErrors(detail) : {},
    }
  }
  return { status, message: genericMessage(status), detail: null, fieldErrors: {} }
}

/**
 * Solo un 2xx con `success: true` es éxito; un 2xx sin el formato esperado se trata como `PARSE_ERROR` (contratos
 * desalineados o un proxy intermedio), igual que haría `fetchBaseQuery`.
 */
export function unwrapApiResponse<T>(status: number, body: unknown): UnwrapResult<T> {
  const ok = status >= 200 && status < 300
  if (ok && isApiResponse(body)) {
    if (body.success) {
      return { data: body.data as T }
    }
    return { error: toApiError(status, body) }
  }
  if (ok) {
    return { error: toApiError('PARSE_ERROR', body) }
  }
  return { error: toApiError(status, body) }
}

export function isApiError(value: unknown): value is ApiError {
  if (!isRecord(value) || typeof value.message !== 'string') {
    return false
  }
  const { status, detail, fieldErrors } = value
  const validStatus =
    typeof status === 'number' || status === 'FETCH_ERROR' || status === 'PARSE_ERROR' || status === 'TIMEOUT_ERROR'
  return validStatus && (detail === null || typeof detail === 'string') && isRecord(fieldErrors)
}

export const MISMATCH_MESSAGE = t('errorMismatch')

/** Mensajes que no dicen nada sin el nombre del campo. */
const NEEDS_FIELD = /^(es obligatori[oa]|(campo|propiedad|valor) no permitid[oa]|valores permitidos|required\b|(field|value) not allowed|allowed values)/i

/**
 * Errores por campo que no se pueden mostrar junto a su campo, en un solo texto sin los nombres internos
 * (`finance.openingCash`), que al usuario no le dicen nada.
 */
export function describeFieldErrors(messages: readonly string[]): string {
  const clear = [...new Set(messages)].filter((message) => !NEEDS_FIELD.test(message))
  return clear.length > 0 ? clear.join('. ') : MISMATCH_MESSAGE
}

/**
 * Texto para mostrar al usuario. En 403/404/409 el backend responde con un mensaje genérico a propósito, así que cada
 * pantalla puede dar el suyo con `overrides` (p. ej. `{ 409: 'Ya existe un cliente con ese documento' }`). Acepta
 * cualquier valor (lo que llegue a un `catch`) y nunca lanza.
 */
export function getErrorMessage(error: unknown, overrides?: Partial<Record<number, string>>): string {
  if (!isApiError(error)) {
    return UNEXPECTED_MESSAGE
  }
  const { status } = error
  if (typeof status === 'number') {
    const override = overrides?.[status]
    if (override !== undefined) {
      return override
    }
    const messages = Object.values(error.fieldErrors)
    if (messages.length > 0) {
      return describeFieldErrors(messages)
    }
    if (DETAILED_STATUSES.has(status)) {
      return error.detail ?? error.message
    }
  }
  return genericMessage(status)
}

/**
 * La escritura pudo haberse confirmado aunque el cliente no recibió respuesta: el gateway corta la llamada gRPC al
 * vencer el deadline (504) pero el servicio pudo haber hecho commit, y el backend no reintenta escrituras. Repetirla
 * a ciegas puede dar 409 o duplicar el efecto; la UI debe volver a consultar el estado antes de ofrecer reintentar.
 */
export function isUncertainWrite(error: unknown): boolean {
  return isApiError(error) && (error.status === 504 || error.status === 'TIMEOUT_ERROR')
}
