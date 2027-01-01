import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { afterAll, afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { makeStore, type AppStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { apiBaseUrl } from '@/shared/config/env'
import { baseApi, companyPath, setRefreshHandler } from './index'
import { isUncertainWrite, type ApiError } from '@/errors/apiError'

const testApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    testGet: build.query<unknown, string>({ query: (path) => path }),
    testPost: build.mutation<unknown, string>({ query: (path) => ({ url: path, method: 'POST', body: {} }) }),
  }),
})

const testUrl = (path: string) => `${apiBaseUrl}${path}`
const okResponse = (data: unknown) => HttpResponse.json({ success: true, message: 'ok', data })
const unauthorizedResponse = () => HttpResponse.json({ success: false, message: 'Se requiere autenticación', data: null }, { status: 401 })

const server = setupServer()
beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => {
  server.resetHandlers()
  setRefreshHandler(null)
})
afterAll(() => server.close())

function storeWithToken(token: string | null = 'old'): AppStore {
  const store = makeStore()
  if (token) store.dispatch(tokenReceived(token))
  return store
}

const dispatchGet = (store: AppStore, path: string) => store.dispatch(testApi.endpoints.testGet.initiate(path))
const apiError = (error: unknown) => error as ApiError

/** `unwrap()` returns the result of the thunk itself, even if the cache is emptied later by sessionExpired. */
async function getRejection(store: AppStore, path: string): Promise<ApiError> {
  try {
    await dispatchGet(store, path).unwrap()
  } catch (error) {
    return apiError(error)
  }
  throw new Error('expected an error')
}

/** Answers 401 except with the new token; it counts the calls. */
function protectedEndpoint(path: string, calls: { count: number }) {
  return http.get(testUrl(path), ({ request }) => {
    calls.count++
    return request.headers.get('Authorization') === 'Bearer new' ? okResponse({ path }) : unauthorizedResponse()
  })
}

describe('baseQuery', () => {
  it('unwraps data on a 200', async () => {
    server.use(http.get(testUrl('/a'), () => okResponse({ id: 7 })))
    const result = await dispatchGet(storeWithToken(), '/a')
    expect(result.data).toEqual({ id: 7 })
  })

  it('sends Authorization only if there is a token', async () => {
    const seen: (string | null)[] = []
    server.use(http.get(testUrl('/h'), ({ request }) => (seen.push(request.headers.get('Authorization')), okResponse(null))))
    await dispatchGet(storeWithToken('abc'), '/h')
    await dispatchGet(storeWithToken(null), '/h')
    expect(seen).toEqual(['Bearer abc', null])
  })

  it('a 400 produces an ApiError with fieldErrors', async () => {
    server.use(http.get(testUrl('/v'), () =>
      HttpResponse.json({ success: false, message: 'Error de validación', data: 'taxId: Es obligatorio' }, { status: 400 })))
    const error = apiError((await dispatchGet(storeWithToken(), '/v')).error)
    expect(error.status).toBe(400)
    expect(error.fieldErrors).toEqual({ taxId: 'Es obligatorio' })
  })

  it('503 with HTML and an empty 504 give a generic ApiError', async () => {
    server.use(
      http.get(testUrl('/html'), () => new HttpResponse('<html>Service Unavailable</html>', { status: 503, headers: { 'Content-Type': 'text/html' } })),
      http.get(testUrl('/empty'), () => new HttpResponse(null, { status: 504 })),
    )
    const store = storeWithToken()
    const html = apiError((await dispatchGet(store, '/html')).error)
    const empty = apiError((await dispatchGet(store, '/empty')).error)
    expect(html).toMatchObject({ status: 503, detail: null })
    expect(html.message).not.toContain('<')
    expect(empty).toMatchObject({ status: 504, detail: null })
  })

  it('after a 401 it renews the token and repeats only once', async () => {
    const calls = { count: 0 }
    server.use(protectedEndpoint('/p', calls))
    const refresh = vi.fn(async () => 'new')
    setRefreshHandler(refresh)
    const store = storeWithToken()
    const result = await dispatchGet(store, '/p')
    expect(result.data).toEqual({ path: '/p' })
    expect(refresh).toHaveBeenCalledTimes(1)
    expect(calls.count).toBe(2)
    expect(store.getState().auth.accessToken).toBe('new')
  })

  it('two concurrent 401s trigger a single refresh', async () => {
    const calls = { count: 0 }
    server.use(protectedEndpoint('/c1', calls), protectedEndpoint('/c2', calls))
    const refresh = vi.fn(() => new Promise<string>((resolve) => setTimeout(() => resolve('new'), 50)))
    setRefreshHandler(refresh)
    const store = storeWithToken()
    const [firstResult, secondResult] = await Promise.all([dispatchGet(store, '/c1'), dispatchGet(store, '/c2')])
    expect(refresh).toHaveBeenCalledTimes(1)
    expect(firstResult.data).toEqual({ path: '/c1' })
    expect(secondResult.data).toEqual({ path: '/c2' })
  })

  it('if the refresh returns null the session expires without repeating', async () => {
    const calls = { count: 0 }
    server.use(protectedEndpoint('/x', calls))
    setRefreshHandler(async () => null)
    const store = storeWithToken()
    const error = await getRejection(store, '/x')
    expect(error.status).toBe(401)
    expect(calls.count).toBe(1)
    await vi.waitFor(() => expect(store.getState().auth.status).toBe('expired'))
    expect(store.getState().auth).toEqual({ accessToken: null, status: 'expired' })
  })

  it('N requests with 401 and a failed refresh: one refresh and one call per request', async () => {
    const paths = ['/n1', '/n2', '/n3', '/n4', '/n5']
    const calls: Record<string, number> = {}
    server.use(...paths.map((path) => http.get(testUrl(path), () => {
      calls[path] = (calls[path] ?? 0) + 1
      return unauthorizedResponse()
    })))
    const refresh = vi.fn(() => new Promise<null>((resolve) => setTimeout(() => resolve(null), 30)))
    setRefreshHandler(refresh)
    const store = storeWithToken()
    const errors = await Promise.all(paths.map((path) => getRejection(store, path)))
    expect(errors.map((error) => error.status)).toEqual([401, 401, 401, 401, 401])
    expect(refresh).toHaveBeenCalledTimes(1)
    expect(Object.values(calls)).toEqual([1, 1, 1, 1, 1])
  })

  it('if the refresh throws the session also expires', async () => {
    server.use(protectedEndpoint('/t', { count: 0 }))
    setRefreshHandler(async () => { throw new Error('keycloak down') })
    const store = storeWithToken()
    expect((await getRejection(store, '/t')).status).toBe(401)
    await vi.waitFor(() => expect(store.getState().auth.status).toBe('expired'))
  })

  it('a 403 neither triggers a refresh nor closes the session', async () => {
    server.use(http.get(testUrl('/f'), () =>
      HttpResponse.json({ success: false, message: 'No se pudo procesar la solicitud', data: null }, { status: 403 })))
    const refresh = vi.fn(async () => 'new')
    setRefreshHandler(refresh)
    const store = storeWithToken()
    expect(apiError((await dispatchGet(store, '/f')).error).status).toBe(403)
    expect(refresh).not.toHaveBeenCalled()
    expect(store.getState().auth).toEqual({ accessToken: 'old', status: 'authenticated' })
  })

  it('a mutation with 504 is called only once and is an uncertain write', async () => {
    let calls = 0
    server.use(http.post(testUrl('/w'), () => (calls++, new HttpResponse(null, { status: 504 }))))
    const result = await storeWithToken().dispatch(testApi.endpoints.testPost.initiate('/w'))
    expect(calls).toBe(1)
    expect('error' in result && isUncertainWrite(result.error)).toBe(true)
  })
})

describe('store', () => {
  it('companySelected clears the baseApi cache', async () => {
    server.use(http.get(testUrl('/cached'), () => okResponse(1)))
    const store = storeWithToken()
    await dispatchGet(store, '/cached')
    expect(Object.keys(store.getState().api.queries)).toHaveLength(1)
    store.dispatch(companySelected(2))
    await Promise.resolve()
    expect(store.getState().api.queries).toEqual({})
    expect(store.getState().activeCompany.companyId).toBe(2)
  })
})

describe('companyPath', () => {
  it.each([0, -1, 1.5])('throws with %s', (id) => {
    expect(() => companyPath(id, '/customers')).toThrow()
  })

  it('builds the path', () => {
    expect(companyPath(1, '/customers')).toBe('/companies/1/customers')
    expect(companyPath(1, 'members/me')).toBe('/companies/1/members/me')
  })
})
