import { baseApi, companyPath } from '@/apis/client'
import type { EffectivePermissionsBody } from '@/types/membership'

export const permissionsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getMyPermissions: build.query<EffectivePermissionsBody, number>({
      query: (companyId) => companyPath(companyId, '/permissions/me'),
      providesTags: ['Permissions'],
    }),
  }),
})

export const { useGetMyPermissionsQuery } = permissionsApi
