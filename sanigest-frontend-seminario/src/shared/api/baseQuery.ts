import type { Dispatch } from '@reduxjs/toolkit'
import type { BaseQueryFn, FetchArgs, FetchBaseQueryError } from '@reduxjs/toolkit/query'
import { fetchBaseQuery } from '@reduxjs/toolkit/query'
import { Mutex } from 'async-mutex'
import { selectAccessToken, sessionExpired, tokenReceived, type AuthState } from '@/features/auth/authSlice'
import { apiBaseUrl } from '@/shared/config/env'
import { toApiError, unwrapApiResponse, type ApiError } from './apiResponse'
import { refreshAccessToken } from './authRefresh'

/** Mayor que el deadline del gateway (10 s): lo normal es recibir su 504 antes de cortar en el cliente. */
export const CLIENT_TIMEOUT_MS = 15_000

/**
 * Serializa el refresh: el refresh token de Keycloak rota y no se puede reutilizar, así que dos refresh en paralelo
 * invalidarían la sesión. Es de módulo porque el refresh token es uno solo por pestaña.
 */
const refreshMutex = new Mutex()

/**
 * Resultado del último refresh. Quien esperaba en el mutex compara la generación con la que vio al empezar: si cambió,
 * ya hubo un refresh por él y no debe hacer otro; si ese refresh falló, devuelve su 401 sin repetir la petición.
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
  // Texto primero: un 503 con HTML o un 504 sin cuerpo no deben producir PARSE_ERROR ni excepciones.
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
  // Sin respuesta HTTP no hay estado que validar; no debería ocurrir con fetchBaseQuery.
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
      // RTK lo llama PARSING_ERROR; en ApiError se conserva el estado HTTP original con el cuerpo como texto.
      return toApiError(error.originalStatus, error.data)
    default:
      // CUSTOM_ERROR: lo produce solo código propio (p. ej. un responseHandler que lanza).
      return toApiError('PARSE_ERROR', undefined)
  }
}

function isUnauthorized(raw: RawResult): boolean {
  return raw.error?.status === 401
}

/**
 * Desenvuelve `ApiResponse` y normaliza los errores a {@link ApiError}. Ante un 401 renueva el token una sola vez y
 * repite la petición: es seguro incluso en escrituras porque el servidor la rechazó sin procesarla. Ningún otro error
 * se reintenta; tras un 504 una escritura pudo haberse confirmado (ver `isUncertainWrite`). Un 403 es una denegación
 * de permisos, no de sesión: nunca dispara el refresh.
 */
/** Debe llamarse con el mutex tomado. */
async function performRefresh(dispatch: Dispatch): Promise<void> {
  const token = await refreshAccessToken()
  refreshGeneration++
  lastRefreshToken = token
  if (token === null) {
    // sessionExpired vacía la caché (resetApiState), lo que aborta las queries en vuelo: se despacha después de que
    // terminen para que quien llamó reciba su 401 y no un aborto.
    setTimeout(() => dispatch(sessionExpired()), 0)
  } else {
    dispatch(tokenReceived(token))
  }
}

/**
 * Refresh fuera de una petición (p. ej. el proactivo de Keycloak al vencer el access token). Pasa por el mismo mutex
 * que el refresh por 401: con refresh tokens que rotan, dos refresh en paralelo cerrarían la sesión.
 */
export function refreshSession(dispatch: Dispatch): Promise<string | null> {
  return refreshMutex.runExclusive(async () => {
    await performRefresh(dispatch)
    return lastRefreshToken
  })
}

export const baseQuery: BaseQueryFn<string | FetchArgs, unknown, ApiError> = async (args, api, extraOptions) => {
  // Si hay un refresh en curso, la petición esperaría a fallar con el token viejo.
  await refreshMutex.waitForUnlock()
  const generation = refreshGeneration
  let raw = await rawBaseQuery(args, api, extraOptions)
  if (!isUnauthorized(raw)) {
    return toResult(raw)
  }

  const release = await refreshMutex.acquire()
  try {
    if (refreshGeneration === generation) {
      // Esta petición es la primera en ver el 401 desde su generación: renueva.
      await performRefresh(api.dispatch)
    }
    if (lastRefreshToken === null) {
      return toResult(raw)
    }
  } finally {
    release()
  }
  // Una sola repetición: es segura incluso en escrituras porque el 401 indica que el servidor no la procesó.
  raw = await rawBaseQuery(args, api, extraOptions)
  return toResult(raw)
}
