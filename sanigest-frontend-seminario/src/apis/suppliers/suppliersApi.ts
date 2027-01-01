import { baseApi, companyPath } from '@/apis/client'
import { isUncertainWrite } from '@/errors/apiError'
import type { Page } from '@/types/api'
import type { ImportResult } from '@/services/data-import/importFile'
import type {
  CreateSupplierRequest, SupplierBody, SupplierDetail, SupplierListItem, SupplierListParams, UpdateSupplierRequest,
} from '@/types/suppliers'

type SupplierKey = { companyId: number; id: string }

const supplierPath = ({ companyId, id }: SupplierKey) => companyPath(companyId, `/suppliers/${encodeURIComponent(id)}`)

/** The creation is not idempotent and is not retried: after a 504 repeating it may give a 409 (duplicate document). */
export const suppliersApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Only the parameters with a value are sent: the server decides the default values. */
    getSuppliers: build.query<Page<SupplierListItem>, SupplierListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/suppliers'),
        params: Object.fromEntries(Object.entries(params).filter(([, value]) => value !== undefined && value !== '' && value !== 0)),
      }),
      providesTags: ['Supplier'],
    }),
    createSupplier: build.mutation<SupplierBody, { companyId: number; body: CreateSupplierRequest }>({
      query: ({ companyId, body }) => ({ url: companyPath(companyId, '/suppliers'), method: 'POST', body }),
      invalidatesTags: ['Supplier'],
    }),
    /** Repeating it does not duplicate: the server skips the ones that already exist. With `validateOnly` it only checks. */
    importSuppliers: build.mutation<ImportResult, { companyId: number; rows: CreateSupplierRequest[]; validateOnly: boolean }>({
      query: ({ companyId, ...body }) => ({ url: companyPath(companyId, '/suppliers/import'), method: 'POST', body }),
      invalidatesTags: (_result, _error, { validateOnly }) => (validateOnly ? [] : ['Supplier']),
    }),
    getSupplier: build.query<SupplierDetail, SupplierKey>({
      query: supplierPath,
      providesTags: ['Supplier'],
    }),
    /** It is not retried: after a 504 it may have been saved, and repeating it would give a 409 because of the version. */
    updateSupplier: build.mutation<SupplierDetail, SupplierKey & { body: UpdateSupplierRequest }>({
      query: ({ body, ...key }) => ({ url: supplierPath(key), method: 'PUT', body }),
      // A rejection changed nothing; after a 504 it may have changed.
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Supplier']),
      // The record opens with what was saved, without showing the previous data for an instant.
      async onQueryStarted({ companyId, id }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(suppliersApi.util.updateQueryData('getSupplier', { companyId, id }, () => data))
        } catch {
          // The screen shows the error.
        }
      },
    }),
  }),
})

export const {
  useCreateSupplierMutation, useGetSupplierQuery, useGetSuppliersQuery, useImportSuppliersMutation, useLazyGetSupplierQuery, useUpdateSupplierMutation,
} = suppliersApi
