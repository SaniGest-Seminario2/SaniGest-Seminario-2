import { baseApi, companyPath } from '@/shared/api'
import type { CreateSupplierRequest, SupplierBody } from '../model/types'

/** El alta no es idempotente y no se reintenta: tras un 504 repetirla puede dar 409 (documento duplicado). */
export const suppliersApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    createSupplier: build.mutation<SupplierBody, { companyId: number; body: CreateSupplierRequest }>({
      query: ({ companyId, body }) => ({ url: companyPath(companyId, '/suppliers'), method: 'POST', body }),
      invalidatesTags: ['Supplier'],
    }),
  }),
})

export const { useCreateSupplierMutation } = suppliersApi
