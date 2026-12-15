import { baseApi } from '@/shared/api'
import type { CompanyBody, CreateCompanyRequest } from '@/shared/types/company'

export const companiesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** No se reintenta: tras un 504 la empresa pudo crearse (ver `isUncertainWrite`). */
    createCompany: build.mutation<CompanyBody, CreateCompanyRequest>({
      query: (body) => ({ url: '/companies', method: 'POST', body }),
      invalidatesTags: ['MyCompanies'],
    }),
  }),
})

export const { useCreateCompanyMutation } = companiesApi
