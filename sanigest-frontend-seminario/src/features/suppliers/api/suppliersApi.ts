import { baseApi, companyPath, type Page } from '@/shared/api'
import type { CreateSupplierRequest, SupplierBody, SupplierListItem, SupplierListParams } from '../model/types'

/** El alta no es idempotente y no se reintenta: tras un 504 repetirla puede dar 409 (documento duplicado). */
export const suppliersApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Solo se envían los parámetros con valor: los valores por defecto los decide el servidor. */
    getSuppliers: build.query<Page<SupplierListItem>, SupplierListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/suppliers'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0)),
      }),
      providesTags: ['Supplier'],
    }),
    createSupplier: build.mutation<SupplierBody, { companyId: number; body: CreateSupplierRequest }>({
      query: ({ companyId, body }) => ({ url: companyPath(companyId, '/suppliers'), method: 'POST', body }),
      invalidatesTags: ['Supplier'],
    }),
  }),
})

export const { useCreateSupplierMutation, useGetSuppliersQuery } = suppliersApi
