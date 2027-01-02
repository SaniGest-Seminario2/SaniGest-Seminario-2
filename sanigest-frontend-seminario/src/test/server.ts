import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { apiBaseUrl } from '@/shared/config/env'

/** Every company has at least one warehouse. With only this one, the forms do not ask for it. */
export const MAIN_WAREHOUSE = {
  id: '0b7f3a52-8c1d-4c55-9e0a-7d5f1c2b3a49', companyId: 1, code: 'ALM-01', name: null, address: null, active: true, isDefault: true, version: 0,
}
export const server = setupServer(
  http.get(`${apiBaseUrl}/companies/:companyId/warehouses`, () => HttpResponse.json({ success: true, message: 'ok', data: [MAIN_WAREHOUSE] })),
)

export const apiUrl = (path: string) => `${apiBaseUrl}${path}`
export const ok = (data: unknown, status = 200) => HttpResponse.json({ success: true, message: 'ok', data }, { status })
export const fail = (status: number, message = 'No se pudo procesar la solicitud', data: string | null = null) =>
  HttpResponse.json({ success: false, message, data }, { status })

export function permissionsHandler(byCompany: Record<number, string[]>) {
  return http.get(apiUrl('/companies/:id/permissions/me'), ({ params }) => {
    const companyId = Number(params.id)
    const permissions = byCompany[companyId]
    if (!permissions) return fail(403)
    return ok({ companyId, membershipId: `m-${companyId}`, role: 'ADMIN', permissions })
  })
}
