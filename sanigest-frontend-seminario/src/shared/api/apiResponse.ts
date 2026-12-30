import { translator } from '@/shared/i18n'
import serverMessages from '@/shared/i18n/es/server'
import type { Schemas } from './schemas'

const t = translator('common')
/** Without the type of each key: the code arrives from the server and {@link isServerCode} checks that it exists. */
const server = translator('server') as (code: string, params: Readonly<Record<string, string>>) => string
/**
 * Base layer to interpret the responses of SaniGest's gateway.
 *
 * The backend wraps everything in {@link ApiResponse}, but not always: Spring's default 400, a proxy's 502/503/504
 * (without a body or with HTML) and network failures arrive in another form. These functions turn any result into a
 * uniform {@link ApiError} without ever throwing, so that the UI has a single error path.
 *
 * They are pure functions: they make no requests and log nothing. The bodies may carry personal data (emails,
 * documents), so they are never copied to the message except for the detail the backend declares fit for the user.
 */

/** Envelope of all the gateway's responses. In errors, `data` is the detail (string) or `null`. */
export type ApiResponse<T> = {
  success: boolean
  message: string
  data: T
  /** In 400, 415 and 429 errors: the same as `data`, with the code of each message. */
  errors?: readonly ServerError[] | null
}

/** A server error. Without a code, `message` is an internal text of the server: it is never shown. */
type ServerError = {
  field: string | null
  code: string | null
  params: Readonly<Record<string, string>>
  message: string
}

/**
 * Non-numeric statuses: the same ones RTK Query's `fetchBaseQuery` uses, so that the future `baseQuery` can pass its
 * errors as they are.
 */
export type ApiErrorStatus = number | 'FETCH_ERROR' | 'PARSE_ERROR' | 'TIMEOUT_ERROR'

export type ApiError = {
  status: ApiErrorStatus
  /** Message fit to be shown. */
  message: string
  /** Detail from the backend (only 400, 415 and 429 carry it) or `null`. */
  detail: string | null
  /** Codes of the server's catalog (`resendLimit`), to tell one error from another without looking at its text. */
  codes?: readonly string[]
  /** Validation errors per field (`taxId` → `Es obligatorio`); empty except in a 400 with the ApiResponse format. */
  fieldErrors: Record<string, string>
}

/** Page of results from the backend; `page` is 0-based. */
export type Page<T> = Omit<Schemas['PageBody.CustomerListItemBody'], 'items'> & { items: T[] }

/** Pagination parameters: `page` 0..10000, `size` 1..100 (the gateway rejects other values with 400). */
export type PageParams = {
  page?: number
  size?: number
}

export type UnwrapResult<T> = { data: T } | { error: ApiError }

/**
 * Our own messages for when the backend does not provide a useful one: in 403/404/409/5xx its message is generic
 * by design (it does not reveal whether the resource exists), and the responses that are not ApiResponse carry no
 * trustworthy one.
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

/** Statuses in which the backend's detail is specific and fit for the user. */
const DETAILED_STATUSES: ReadonlySet<number> = new Set([400, 415, 429])

/** Valid field name: `taxId`, `body`, `items[0].price`, `Content-Type`. */
const FIELD_NAME = /^[A-Za-z_][\w.\-[\]]*$/

function genericMessage(status: ApiErrorStatus): string {
  return GENERIC_MESSAGES[String(status)] ?? UNEXPECTED_MESSAGE
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

/**
 * Requires a boolean `success` and a string `message`. It does not require `data`: whoever consumes it validates the
 * content, and a Spring 400 (`{ timestamp, status, error, path }`) must not slip through as an ApiResponse.
 */
export function isApiResponse(value: unknown): value is ApiResponse<unknown> {
  return isRecord(value) && typeof value.success === 'boolean' && typeof value.message === 'string'
}

/**
 * Turns `"field: message; field2: message"` into a map. It is split only at the first `": "` because the message may
 * contain `:` (`Valores: A, B`). A segment without a valid field prefix is considered a continuation of the previous
 * message (a message may contain `; `). If a field is repeated the first message is kept, which is the one the backend
 * reported first.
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

/**
 * The text of the errors in the user's language, in the form of `data`: `"field: message; field2: message"`. One
 * without a code gives the status's generic message: its text is technical and does not depend on the user's language.
 */
function translated(status: ApiErrorStatus, errors: readonly ServerError[]): string {
  return errors.map(({ field, code, params }) =>
    `${field ? `${field}: ` : ''}${isServerCode(code) ? server(code, params) : genericMessage(status)}`).join('; ')
}

/**
 * Normalizes any error response. With an ApiResponse its message and its detail are respected; without it a generic
 * message per status is used and never the body (it may be a proxy's HTML or a Spring body with internal paths).
 */
export function toApiError(status: ApiErrorStatus, body: unknown): ApiError {
  if (isApiResponse(body)) {
    const errors = serverErrors(body.errors)
    const text = errors.length > 0 ? translated(status, errors) : null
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
 * Only a 2xx with `success: true` is a success; a 2xx without the expected format is treated as `PARSE_ERROR`
 * (misaligned contracts or a proxy in between), just as `fetchBaseQuery` would.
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

/** Messages that say nothing without the field's name. */
const NEEDS_FIELD = /^(es obligatori[oa]|(campo|propiedad|valor) no permitid[oa]|valores permitidos|required\b|(field|value) not allowed|allowed values)/i

/**
 * Errors per field that cannot be shown next to their field, in a single text without the internal names
 * (`finance.openingCash`), which mean nothing to the user.
 */
export function describeFieldErrors(messages: readonly string[]): string {
  const clear = [...new Set(messages)].filter((message) => !NEEDS_FIELD.test(message))
  return clear.length > 0 ? clear.join('. ') : MISMATCH_MESSAGE
}

/**
 * Text to show to the user. In 403/404/409 the backend answers with a generic message on purpose, so each screen can
 * give its own with `overrides` (e.g. `{ 409: 'Ya existe un cliente con ese documento' }`). It accepts any value
 * (whatever reaches a `catch`) and never throws.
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
 * The write may have been committed even though the client received no response: the gateway cuts the gRPC call when
 * the deadline expires (504) but the service may have committed, and the backend does not retry writes. Repeating it
 * blindly may give 409 or duplicate the effect; the UI must query the state again before offering to retry.
 */
export function isUncertainWrite(error: unknown): boolean {
  return isApiError(error) && (error.status === 504 || error.status === 'TIMEOUT_ERROR')
}
