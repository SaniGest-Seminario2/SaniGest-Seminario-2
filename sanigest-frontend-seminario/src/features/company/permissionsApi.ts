import { baseApi, companyPath } from '@/shared/api'
import type { EffectivePermissionsBody } from '@/shared/types/session'

export const permissionsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getMyPermissions: build.query<EffectivePermissionsBody, number>({
      query: (companyId) => companyPath(companyId, '/permissions/me'),
      providesTags: ['Permissions'],
    }),
  }),
})

export const { useGetMyPermissionsQuery } = permissionsApi
