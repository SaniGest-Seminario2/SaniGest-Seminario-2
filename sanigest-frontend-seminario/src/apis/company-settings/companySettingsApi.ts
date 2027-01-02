import { baseApi, companyPath } from '@/apis/client'
import type { CompanySettingsBody, UpdateCompanySettingsRequest } from '@/types/companySettings'

/** Contract: docs/api/company-settings.md (implemented in company-service and the gateway). */
export const companySettingsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getCompanySettings: build.query<CompanySettingsBody, number>({
      query: (companyId) => companyPath(companyId, '/settings'),
      providesTags: (_result, _error, companyId) => [{ type: 'CompanySettings', id: companyId }],
    }),
    /**
     * It is not retried (after a 504 it may have been committed). The response replaces the cache instead of
     * invalidating it: it is the version just saved and a refetch would add nothing.
     */
    updateCompanySettings: build.mutation<CompanySettingsBody, { companyId: number; body: UpdateCompanySettingsRequest }>({
      query: ({ companyId, body }) => ({ url: companyPath(companyId, '/settings'), method: 'PUT', body }),
      // The list of companies carries each one's language.
      invalidatesTags: (_result, error) => (error ? [] : ['MyCompanies']),
      async onQueryStarted({ companyId }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(companySettingsApi.util.upsertQueryData('getCompanySettings', companyId, data))
        } catch {
          // The screen handles the error.
        }
      },
    }),
  }),
})

export const { useGetCompanySettingsQuery, useUpdateCompanySettingsMutation } = companySettingsApi
