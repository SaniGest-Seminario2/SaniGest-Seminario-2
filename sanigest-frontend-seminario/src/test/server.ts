import { http, HttpResponse } from 'msw'
import { setupServer } from 'msw/node'
import { apiBaseUrl } from '@/shared/config/env'

export const server = setupServer()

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
