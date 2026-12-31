import { render } from '@testing-library/react'
import { http } from 'msw'
import type { ReactNode } from 'react'
import { Provider } from 'react-redux'
import { createMemoryRouter, RouterProvider } from 'react-router'
import { makeStore } from '@/app/store'
import { tokenReceived } from '@/features/auth/authSlice'
import { companySelected } from '@/features/company/activeCompanySlice'
import type { MembershipStatus, Role } from '@/shared/types/session'
import { apiUrl, fail, ok, server } from '@/test/server'
import type { MembershipBody } from '../model/types'

export const ME = '11111111-aaaa-4aaa-8aaa-111111111111'
export const ANA = '22222222-bbbb-4bbb-8bbb-222222222222'
export const LUIS = '33333333-cccc-4ccc-8ccc-333333333333'

export const me = { id: ME, firstName: 'Rosa', lastName: 'Díaz', email: 'rosa@example.com', phone: null, avatarUrl: null,
  emailVerified: true, locale: 'es-DO', timezone: 'America/Santo_Domingo', status: 'ACTIVE', createdAt: null, updatedAt: null }

export function member(userId: string, role: Role, status: MembershipStatus = 'ACTIVE'): MembershipBody {
  return { membershipId: `m-${userId}`, companyId: 1, userId, role, status, joinedAt: '2026-01-10T14:00:00Z', updatedAt: '2026-01-10T14:00:00Z',
    firstName: null, lastName: null, email: null }
}

export const page = (items: MembershipBody[]) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: 1 })

export const company = {
  id: 1, name: 'Ferretería Sol', legalName: 'Ferretería Sol SRL', taxId: '131234567', companyType: 'SRL',
  economicActivity: 'RETAIL', email: null, phone: null, country: 'DO', province: null, municipality: null, address: null, currency: 'DOP',
}

/** Actor with their role and permissions in company 1; it counts the calls to permissions to verify invalidations. */
export function mockActorBackend(role: Role, permissions: string[]) {
  const calls = { permissions: 0 }
  server.use(
    http.get(apiUrl('/users/me'), () => ok(me)),
    http.get(apiUrl('/companies/:id/permissions/me'), ({ params }) => {
      calls.permissions++
      return Number(params.id) === 1 ? ok({ companyId: 1, membershipId: 'm-me', role, permissions }) : fail(403)
    }),
  )
  return calls
}

export function renderAt(path: string, routePath: string, element: ReactNode) {
  const store = makeStore()
  store.dispatch(tokenReceived('t'))
  store.dispatch(companySelected(1))
  const router = createMemoryRouter([{ path: routePath, element }], { initialEntries: [path] })
  render(<Provider store={store}><RouterProvider router={router} /></Provider>)
  return { store, router }
}
