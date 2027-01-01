import { isApiError } from './apiError'

/**
 * The contracts' per-field errors use `lines[0].quantity`; react-hook-form (`useFieldArray`), `lines.0.quantity`.
 * They are translated in each API's `transformErrorResponse` so that the screens do not depend on the server's format.
 */
export function toFormFieldErrors(error: unknown): unknown {
  if (!isApiError(error)) return error
  const fieldErrors = Object.fromEntries(Object.entries(error.fieldErrors).map(([field, message]) => [field.replace(/\[(\d+)\]/g, '.$1'), message]))
  return { ...error, fieldErrors }
}

/** Path of a zod issue → the contract's (`lines[0].quantity`), for the mocks. */
export const toApiPath = (path: readonly PropertyKey[]) =>
  path.map((part, index) => (typeof part === 'number' ? `[${part}]` : `${index === 0 ? '' : '.'}${String(part)}`)).join('')
