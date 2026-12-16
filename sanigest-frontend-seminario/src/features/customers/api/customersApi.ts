import { baseApi, companyPath } from '@/shared/api'
import type { CreateCustomerRequest, CustomerBody } from '../model/types'

/** El alta no es idempotente y no se reintenta: tras un 504 repetirla puede dar 409 (documento duplicado). */
export const customersApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    createCustomer: build.mutation<CustomerBody, { companyId: number; body: CreateCustomerRequest }>({
      query: ({ companyId, body }) => ({ url: companyPath(companyId, '/customers'), method: 'POST', body }),
      invalidatesTags: ['Customer'],
    }),
  }),
})

export const { useCreateCustomerMutation } = customersApi
