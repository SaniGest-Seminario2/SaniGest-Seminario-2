import type { FieldValues, Path, UseFormSetError } from 'react-hook-form'
import { describeFieldErrors, getErrorMessage, isApiError } from '@/shared/api'

/**
 * Lleva los errores por campo de un 400 a los campos del formulario y devuelve el resto como mensaje general (para un
 * `Alert`), o null si todo quedó asignado. Solo se asignan campos que existen en el formulario: un campo desconocido
 * (`body`, o uno que el formulario no muestra) no debe perderse, así que va al mensaje general, sin su nombre interno.
 *
 * Para errores que no son 400 por campo devuelve el texto de `getErrorMessage`; quien llama puede reemplazarlo antes
 * por uno propio según el contexto (403, 409…).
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
