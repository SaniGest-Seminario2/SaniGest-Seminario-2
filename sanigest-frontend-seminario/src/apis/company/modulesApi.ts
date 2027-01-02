import { baseApi, companyPath } from '@/apis/client'
import type { CompanyModule, CompanyModuleBody } from '@/types/company'

export const modulesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getCompanyModules: build.query<CompanyModuleBody[], number>({
      query: (companyId) => companyPath(companyId, '/modules'),
      providesTags: ['CompanyModule'],
    }),
    /** Also after an error: a 504 may have been applied. The menu follows the permissions. */
    updateCompanyModule: build.mutation<CompanyModuleBody[], { companyId: number; module: CompanyModule; enabled: boolean }>({
      query: ({ companyId, module, enabled }) => ({ url: companyPath(companyId, `/modules/${module}`), method: 'PUT', body: { enabled } }),
      invalidatesTags: ['CompanyModule', 'Permissions'],
    }),
  }),
})

export const { useGetCompanyModulesQuery, useUpdateCompanyModuleMutation } = modulesApi
