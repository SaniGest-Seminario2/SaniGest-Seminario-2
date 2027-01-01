import { isApiResponse, toApiError, type ApiError } from '@/errors/apiError'

export type UnwrapResult<T> = { data: T } | { error: ApiError }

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
