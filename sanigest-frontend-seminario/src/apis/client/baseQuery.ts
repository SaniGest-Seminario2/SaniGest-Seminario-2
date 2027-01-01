import type { Dispatch } from '@reduxjs/toolkit'
import type { BaseQueryFn, FetchArgs, FetchBaseQueryError } from '@reduxjs/toolkit/query'
import { fetchBaseQuery } from '@reduxjs/toolkit/query'
import { Mutex } from 'async-mutex'
import { selectAccessToken, sessionExpired, tokenReceived, type AuthState } from '@/store/slices/authSlice'
import { apiBaseUrl } from '@/shared/config/env'
import { toApiError, type ApiError } from '@/errors/apiError'
import { unwrapApiResponse } from './apiResponse'
import { refreshAccessToken } from './authRefresh'

/** Greater than the gateway's deadline (10 s): the normal thing is to receive its 504 before cutting off on the client. */
export const CLIENT_TIMEOUT_MS = 15_000

/**
 * Serializes the refresh: Keycloak's refresh token rotates and cannot be reused, so two refreshes in parallel would
 * invalidate the session. It is module-level because there is only one refresh token per tab.
 */
const refreshMutex = new Mutex()

/**
 * Result of the last refresh. Whoever was waiting on the mutex compares the generation with the one they saw at the
 * start: if it changed, there was already a refresh on their behalf and they must not do another; if that refresh
 * failed, it returns its 401 without repeating the request.
 */
let refreshGeneration = 0
let lastRefreshToken: string | null = null

const rawBaseQuery = fetchBaseQuery({
  baseUrl: apiBaseUrl,
  timeout: CLIENT_TIMEOUT_MS,
  prepareHeaders(headers, { getState }) {
    const token = selectAccessToken(getState() as { auth: AuthState })
    if (token) {
      headers.set('Authorization', `Bearer ${token}`)
    }
    return headers
  },
  // Text first: a 503 with HTML or a 504 without a body must not produce PARSE_ERROR or exceptions.
  async responseHandler(response) {
    const text = await response.text()
    if (text === '') {
      return undefined
    }
    try {
      return JSON.parse(text) as unknown
    } catch {
      return text
    }
  },
})

type RawResult = Awaited<ReturnType<typeof rawBaseQuery>>

function toResult(raw: RawResult): { data: unknown } | { error: ApiError } {
  if (raw.error) {
    return { error: fromFetchError(raw.error) }
  }
  // Without an HTTP response there is no status to validate; it should not happen with fetchBaseQuery.
  const status = raw.meta?.response?.status
  if (status === undefined) {
    return { error: toApiError('PARSE_ERROR', undefined) }
  }
  return unwrapApiResponse<unknown>(status, raw.data)
}

function fromFetchError(error: FetchBaseQueryError): ApiError {
  if (typeof error.status === 'number') {
    return toApiError(error.status, error.data)
  }
  switch (error.status) {
    case 'FETCH_ERROR':
    case 'TIMEOUT_ERROR':
      return toApiError(error.status, undefined)
    case 'PARSING_ERROR':
      // RTK calls it PARSING_ERROR; in ApiError the original HTTP status is kept with the body as text.
      return toApiError(error.originalStatus, error.data)
    default:
      // CUSTOM_ERROR: only our own code produces it (e.g. a responseHandler that throws).
      return toApiError('PARSE_ERROR', undefined)
  }
}

function isUnauthorized(raw: RawResult): boolean {
  return raw.error?.status === 401
}

/**
 * Unwraps `ApiResponse` and normalizes the errors to {@link ApiError}. On a 401 it renews the token only once and
 * repeats the request: it is safe even for writes because the server rejected it without processing it. No other
 * error is retried; after a 504 a write may have been committed (see `isUncertainWrite`). A 403 is a denial of
 * permissions, not of the session: it never triggers the refresh.
 */
/** It must be called with the mutex held. */
async function performRefresh(dispatch: Dispatch): Promise<void> {
  const token = await refreshAccessToken()
  refreshGeneration++
  lastRefreshToken = token
  if (token === null) {
    // sessionExpired empties the cache (resetApiState), which aborts the queries in flight: it is dispatched after
    // they finish so that the caller receives its 401 and not an abort.
    setTimeout(() => dispatch(sessionExpired()), 0)
  } else {
    dispatch(tokenReceived(token))
  }
}

/**
 * Refresh outside a request (e.g. Keycloak's proactive one when the access token expires). It goes through the same
 * mutex as the refresh caused by a 401: with refresh tokens that rotate, two refreshes in parallel would close the
 * session.
 */
export function refreshSession(dispatch: Dispatch): Promise<string | null> {
  return refreshMutex.runExclusive(async () => {
    await performRefresh(dispatch)
    return lastRefreshToken
  })
}

export const baseQuery: BaseQueryFn<string | FetchArgs, unknown, ApiError> = async (args, baseQueryApi, extraOptions) => {
  // If there is a refresh in progress, the request would wait only to fail with the old token.
  await refreshMutex.waitForUnlock()
  const generation = refreshGeneration
  let raw = await rawBaseQuery(args, baseQueryApi, extraOptions)
  if (!isUnauthorized(raw)) {
    return toResult(raw)
  }

  const release = await refreshMutex.acquire()
  try {
    if (refreshGeneration === generation) {
      // This request is the first one to see the 401 since its generation: it renews.
      await performRefresh(baseQueryApi.dispatch)
    }
    if (lastRefreshToken === null) {
      return toResult(raw)
    }
  } finally {
    release()
  }
  // A single repetition: it is safe even for writes because the 401 indicates that the server did not process it.
  raw = await rawBaseQuery(args, baseQueryApi, extraOptions)
  return toResult(raw)
}
