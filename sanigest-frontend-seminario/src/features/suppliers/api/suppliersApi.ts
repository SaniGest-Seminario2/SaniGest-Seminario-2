import { baseApi, companyPath, isUncertainWrite, type Page } from '@/shared/api'
import type { ImportResult } from '@/features/data-import/model/importer'
import type {
  CreateSupplierRequest, SupplierBody, SupplierDetail, SupplierListItem, SupplierListParams, UpdateSupplierRequest,
} from '../model/types'

type SupplierKey = { companyId: number; id: string }

const supplierPath = ({ companyId, id }: SupplierKey) => companyPath(companyId, `/suppliers/${encodeURIComponent(id)}`)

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
    /** Repetirla no duplica: el servidor omite los que ya existen. Con `validateOnly` solo comprueba. */
    importSuppliers: build.mutation<ImportResult, { companyId: number; rows: CreateSupplierRequest[]; validateOnly: boolean }>({
      query: ({ companyId, ...body }) => ({ url: companyPath(companyId, '/suppliers/import'), method: 'POST', body }),
      invalidatesTags: (_result, _error, { validateOnly }) => (validateOnly ? [] : ['Supplier']),
    }),
    getSupplier: build.query<SupplierDetail, SupplierKey>({
      query: supplierPath,
      providesTags: ['Supplier'],
    }),
    /** No se reintenta: tras un 504 pudo guardarse, y repetirla daría 409 por la versión. */
    updateSupplier: build.mutation<SupplierDetail, SupplierKey & { body: UpdateSupplierRequest }>({
      query: ({ body, ...key }) => ({ url: supplierPath(key), method: 'PUT', body }),
      // Un rechazo no cambió nada; tras un 504 sí pudo cambiar.
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Supplier']),
      // La ficha se abre con lo guardado, sin mostrar un instante los datos anteriores.
      async onQueryStarted({ companyId, id }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(suppliersApi.util.updateQueryData('getSupplier', { companyId, id }, () => data))
        } catch {
          // El error lo muestra la pantalla.
        }
      },
    }),
  }),
})

export const {
  useCreateSupplierMutation, useGetSupplierQuery, useGetSuppliersQuery, useImportSuppliersMutation, useLazyGetSupplierQuery, useUpdateSupplierMutation,
} = suppliersApi
