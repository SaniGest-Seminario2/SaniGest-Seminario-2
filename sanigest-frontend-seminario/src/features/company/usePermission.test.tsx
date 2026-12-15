// @vitest-environment jsdom
import { act, renderHook, waitFor } from '@testing-library/react'
import type { ReactNode } from 'react'
import { Provider } from 'react-redux'
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest'
import { makeStore, type AppStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { permissionsHandler, server } from '@/test/server'
import type { Permission } from '@/shared/types/permissions'
import { companySelected } from './activeCompanySlice'
import { usePermission, useRole } from './usePermission'

beforeAll(() => server.listen({ onUnhandledFrame: 'error' }))
afterEach(() => server.resetHandlers())
afterAll(() => server.close())

function setup(permission: Permission | Permission[], companyId: number | null = 1) {
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  if (companyId !== null) store.dispatch(companySelected(companyId))
  const wrapper = ({ children }: { children: ReactNode }) => <Provider store={store}>{children}</Provider>
  const hook = renderHook(() => ({ allowed: usePermission(permission), role: useRole() }), { wrapper })
  return { store, ...hook }
}

describe('usePermission', () => {
  it('es true con todos los permisos', async () => {
    server.use(permissionsHandler({ 1: ['MEMBERS_READ', 'MEMBERS_INVITE'] }))
    const { result } = setup(['MEMBERS_READ', 'MEMBERS_INVITE'])
    await waitFor(() => expect(result.current.allowed).toBe(true))
    expect(result.current.role).toBe('ADMIN')
  })

  it('es false si falta uno', async () => {
    server.use(permissionsHandler({ 1: ['MEMBERS_READ'] }))
    const { result } = setup(['MEMBERS_READ', 'MEMBERS_INVITE'])
    await waitFor(() => expect(result.current.role).toBe('ADMIN'))
    expect(result.current.allowed).toBe(false)
  })

  it('es false con una lista vacía (denegación por defecto)', async () => {
    server.use(permissionsHandler({ 1: ['MEMBERS_READ'] }))
    const { result } = setup([])
    await waitFor(() => expect(result.current.role).toBe('ADMIN'))
    expect(result.current.allowed).toBe(false)
  })

  it('es false mientras cargan y sin empresa activa', () => {
    server.use(permissionsHandler({ 1: ['MEMBERS_READ'] }))
    expect(setup('MEMBERS_READ').result.current.allowed).toBe(false)
    expect(setup('MEMBERS_READ', null).result.current).toEqual({ allowed: false, role: null })
  })

  it('al cambiar de empresa no conserva el permiso de la anterior', async () => {
    server.use(permissionsHandler({ 1: ['CUSTOMERS_CREATE'], 2: ['MEMBERS_READ'] }))
    const { result, store } = setup('CUSTOMERS_CREATE')
    await waitFor(() => expect(result.current.allowed).toBe(true))
    act(() => { (store as AppStore).dispatch(companySelected(2)) })
    expect(result.current.allowed).toBe(false)
    await waitFor(() => expect(store.getState().api.queries['getMyPermissions(2)']?.status).toBe('fulfilled'))
    expect(result.current.allowed).toBe(false)
  })
})
