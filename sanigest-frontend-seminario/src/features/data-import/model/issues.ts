import type { ZodError } from 'zod'

/** Primer mensaje de cada campo. */
export function issuesByField<F extends string>(error: ZodError): Partial<Record<F, string>> {
  const result: Record<string, string> = {}
  for (const { path, message } of error.issues) result[String(path[0])] ??= message
  return result as Partial<Record<F, string>>
}
