import type { FieldValues, Path, UseFormSetError } from 'react-hook-form'
import { describeFieldErrors, getErrorMessage, isApiError } from '@/shared/api'

/**
 * Takes the per-field errors of a 400 to the form's fields and returns the rest as a general message (for an `Alert`),
 * or null if everything was assigned. Only fields that exist in the form are assigned: an unknown field (`body`, or
 * one the form does not show) must not be lost, so it goes to the general message, without its internal name.
 *
 * For errors that are not a per-field 400 it returns the text of `getErrorMessage`; the caller can replace it
 * beforehand with its own according to the context (403, 409…).
 */
export function applyServerErrors<T extends FieldValues>(
  error: unknown,
  setError: UseFormSetError<T>,
  fields: readonly Path<T>[],
): string | null {
  if (!isApiError(error) || error.status !== 400 || Object.keys(error.fieldErrors).length === 0) {
    return getErrorMessage(error)
  }
  const known = new Set<string>(fields)
  const rest: string[] = []
  let first = true
  for (const [field, message] of Object.entries(error.fieldErrors)) {
    if (known.has(field)) {
      setError(field as Path<T>, { type: 'server', message }, { shouldFocus: first })
      first = false
    } else {
      rest.push(message)
    }
  }
  return rest.length > 0 ? describeFieldErrors(rest) : null
}
