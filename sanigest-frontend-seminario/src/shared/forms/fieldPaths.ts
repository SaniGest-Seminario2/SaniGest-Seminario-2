import { isApiError } from '@/shared/api'

/**
 * Los errores por campo de los contratos usan `lines[0].quantity`; react-hook-form (`useFieldArray`), `lines.0.quantity`.
 * Se traducen en el `transformErrorResponse` de cada API para que las pantallas no dependan del formato del servidor.
 */
export function toFormFieldErrors(error: unknown): unknown {
  if (!isApiError(error)) return error
  const fieldErrors = Object.fromEntries(Object.entries(error.fieldErrors).map(([field, message]) => [field.replace(/\[(\d+)\]/g, '.$1'), message]))
  return { ...error, fieldErrors }
}

/** Ruta de un issue de zod → la del contrato (`lines[0].quantity`), para los mocks. */
export const toApiPath = (path: readonly PropertyKey[]) =>
  path.map((part, i) => (typeof part === 'number' ? `[${part}]` : `${i === 0 ? '' : '.'}${String(part)}`)).join('')
