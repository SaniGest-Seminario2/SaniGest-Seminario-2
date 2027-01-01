// @vitest-environment jsdom
import { act, renderHook, waitFor } from '@testing-library/react'
import type { ReactNode } from 'react'
import { Provider } from 'react-redux'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { makeStore, type AppStore } from '@/store/store'
import { tokenReceived } from '@/store/slices/authSlice'
import { http } from 'msw'
import { teamApi } from '@/apis/team/teamApi'
import { apiUrl, fail, permissionsHandler, server } from '@/test/server'
import type { Permission } from '@/types/permissions'
import { companySelected } from '@/store/slices/activeCompanySlice'
import { usePermission, useRole } from './usePermission'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

function setup(permission: Permission | Permission[], companyId: number | null = 1) {
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  if (companyId !== null) store.dispatch(companySelected(companyId))
  const StoreWrapper = ({ children }: { children: ReactNode }) => <Provider store={store}>{children}</Provider>
  const hook = renderHook(() => ({ allowed: usePermission(permission), role: useRole() }), { wrapper: StoreWrapper })
  return { store, ...hook }
}

describe('usePermission', () => {
  it('is true with all the permissions', async () => {
    server.use(permissionsHandler({ 1: ['MEMBERS_READ', 'MEMBERS_INVITE'] }))
    const { result } = setup(['MEMBERS_READ', 'MEMBERS_INVITE'])
    await waitFor(() => expect(result.current.allowed).toBe(true))
    expect(result.current.role).toBe('ADMIN')
  })

  it('is false if one is missing', async () => {
    server.use(permissionsHandler({ 1: ['MEMBERS_READ'] }))
    const { result } = setup(['MEMBERS_READ', 'MEMBERS_INVITE'])
    await waitFor(() => expect(result.current.role).toBe('ADMIN'))
    expect(result.current.allowed).toBe(false)
  })

  it('is false with an empty list (deny by default)', async () => {
    server.use(permissionsHandler({ 1: ['MEMBERS_READ'] }))
    const { result } = setup([])
    await waitFor(() => expect(result.current.role).toBe('ADMIN'))
    expect(result.current.allowed).toBe(false)
  })

  it('is false while loading and without an active company', () => {
    server.use(permissionsHandler({ 1: ['MEMBERS_READ'] }))
    expect(setup('MEMBERS_READ').result.current.allowed).toBe(false)
    expect(setup('MEMBERS_READ', null).result.current).toEqual({ allowed: false, role: null })
  })

  it('a 403 requests the permissions again: the role change shows without reloading', async () => {
    server.use(permissionsHandler({ 1: ['MEMBERS_READ'] }))
    const { result, store } = setup('MEMBERS_READ')
    await waitFor(() => expect(result.current.allowed).toBe(true))
    server.use(permissionsHandler({ 1: ['COMPANY_READ'] }), http.get(apiUrl('/companies/1'), () => fail(403)))
    await act(async () => { await store.dispatch(teamApi.endpoints.getCompany.initiate(1)) })
    await waitFor(() => expect(result.current.allowed).toBe(false))
    expect(result.current.role).toBe('ADMIN')
  })

  it('if the membership is revoked (403 on requesting permissions) it neither keeps the previous ones nor loops', async () => {
    server.use(permissionsHandler({ 1: ['MEMBERS_READ'] }))
    const { result, store } = setup('MEMBERS_READ')
    await waitFor(() => expect(result.current.allowed).toBe(true))
    let calls = 0
    server.use(http.get(apiUrl('/companies/1/permissions/me'), () => { calls++; return fail(403) }))
    act(() => { store.dispatch(teamApi.util.invalidateTags(['Permissions'])) })
    await waitFor(() => expect(result.current).toEqual({ allowed: false, role: null }))
    await new Promise((resolve) => setTimeout(resolve, 50))
    expect(calls).toBe(1)
  })

  it('a network failure on reload does not remove the permissions already known', async () => {
    server.use(permissionsHandler({ 1: ['MEMBERS_READ'] }))
    const { result, store } = setup('MEMBERS_READ')
    await waitFor(() => expect(result.current.allowed).toBe(true))
    server.use(http.get(apiUrl('/companies/1/permissions/me'), () => fail(503)))
    act(() => { store.dispatch(teamApi.util.invalidateTags(['Permissions'])) })
    await waitFor(() => expect(store.getState().api.queries['getMyPermissions(1)']?.status).toBe('rejected'))
    expect(result.current.allowed).toBe(true)
  })

  it("switching company does not keep the previous one's permission", async () => {
    server.use(permissionsHandler({ 1: ['CUSTOMERS_CREATE'], 2: ['MEMBERS_READ'] }))
    const { result, store } = setup('CUSTOMERS_CREATE')
    await waitFor(() => expect(result.current.allowed).toBe(true))
    act(() => { (store as AppStore).dispatch(companySelected(2)) })
    expect(result.current.allowed).toBe(false)
    await waitFor(() => expect(store.getState().api.queries['getMyPermissions(2)']?.status).toBe('fulfilled'))
    expect(result.current.allowed).toBe(false)
  })
})
