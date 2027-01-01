import { baseApi } from '@/apis/client'
import type { CompanyBody, CreateCompanyRequest } from '@/types/company'

export const companiesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** It is not retried: after a 504 the company may have been created (see `isUncertainWrite`). */
    createCompany: build.mutation<CompanyBody, CreateCompanyRequest>({
      query: (body) => ({ url: '/companies', method: 'POST', body }),
      invalidatesTags: ['MyCompanies'],
    }),
  }),
})

export const { useCreateCompanyMutation } = companiesApi
