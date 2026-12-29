import { baseApi, companyPath, isUncertainWrite, type Page } from '@/shared/api'
import type { ImportResult } from '@/features/data-import/model/importer'
import type {
  CreateCustomerRequest, CustomerBody, CustomerDetail, CustomerListItem, CustomerListParams, CustomersSummary,
  UpdateCustomerRequest,
} from '../model/types'

type CustomerKey = { companyId: number; id: string }

const customerPath = ({ companyId, id }: CustomerKey) => companyPath(companyId, `/customers/${encodeURIComponent(id)}`)

/** El alta no es idempotente y no se reintenta: tras un 504 repetirla puede dar 409 (documento duplicado). */
export const customersApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Solo se envían los parámetros con valor: los valores por defecto los decide el servidor. */
    getCustomers: build.query<Page<CustomerListItem>, CustomerListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/customers'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0)),
      }),
      providesTags: ['Customer'],
    }),
    getCustomersSummary: build.query<CustomersSummary, number>({
      query: (companyId) => companyPath(companyId, '/customers/summary'),
      providesTags: ['Customer'],
    }),
    createCustomer: build.mutation<CustomerBody, { companyId: number; body: CreateCustomerRequest }>({
      query: ({ companyId, body }) => ({ url: companyPath(companyId, '/customers'), method: 'POST', body }),
      invalidatesTags: ['Customer'],
    }),
    /** Repetirla no duplica: el servidor omite los que ya existen. Con `validateOnly` solo comprueba. */
    importCustomers: build.mutation<ImportResult, { companyId: number; rows: CreateCustomerRequest[]; validateOnly: boolean }>({
      query: ({ companyId, ...body }) => ({ url: companyPath(companyId, '/customers/import'), method: 'POST', body }),
      invalidatesTags: (_result, _error, { validateOnly }) => (validateOnly ? [] : ['Customer']),
    }),
    getCustomer: build.query<CustomerDetail, CustomerKey>({
      query: customerPath,
      providesTags: ['Customer'],
    }),
    /** No se reintenta: tras un 504 pudo guardarse, y repetirla daría 409 por la versión. */
    updateCustomer: build.mutation<CustomerDetail, CustomerKey & { body: UpdateCustomerRequest }>({
      query: ({ body, ...key }) => ({ url: customerPath(key), method: 'PUT', body }),
      // Un rechazo no cambió nada; tras un 504 sí pudo cambiar.
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Customer']),
      // La ficha se abre con lo guardado, sin mostrar un instante los datos anteriores.
      async onQueryStarted({ companyId, id }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(customersApi.util.updateQueryData('getCustomer', { companyId, id }, () => data))
        } catch {
          // El error lo muestra la pantalla.
        }
      },
    }),
  }),
})

export const {
  useCreateCustomerMutation, useGetCustomerQuery, useGetCustomersQuery, useGetCustomersSummaryQuery,
  useImportCustomersMutation, useLazyGetCustomerQuery, useLazyGetCustomersQuery, useUpdateCustomerMutation,
} = customersApi
