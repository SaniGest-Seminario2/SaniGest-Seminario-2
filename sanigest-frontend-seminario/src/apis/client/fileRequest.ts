import { downloadFile } from '@/shared/lib/download'
import type { ApiError } from '@/errors/apiError'

/** Uploading or downloading 5 MB with a slow connection takes longer than a normal request. */
export const FILE_TIMEOUT_MS = 60_000

/** Only the parameters with a value: the server decides the default values. */
export const withValue = (params: object) =>
  Object.fromEntries(Object.entries(params).filter(([, value]) => value !== undefined && value !== '' && value !== 0))

/** Without the empty ones. Unlike `withValue`, a 0 is sent: it may be a version or a limit. */
export const withoutEmptyValues = (values: object) => Object.fromEntries(Object.entries(values).filter(([, value]) => value !== undefined && value !== ''))

/** A file arrives as is; it is wrapped as an `ApiResponse` so as to share the handling of errors, which are. */
export const fileRequest = (url: string, params: Record<string, unknown> = {}) => ({
  url, params, timeout: FILE_TIMEOUT_MS,
  responseHandler: async (response: Response): Promise<unknown> =>
    (response.ok ? { success: true, message: '', data: await response.blob() } : response.json().catch(() => undefined)),
})

/** Downloads the file and does not return it: a `Blob` must not stay in the store. */
export function toSaveResult(result: { data?: unknown; error?: ApiError }, name: string): { data: null } | { error: ApiError } {
  if (result.error) return { error: result.error }
  downloadFile(name, result.data as Blob)
  return { data: null }
}
