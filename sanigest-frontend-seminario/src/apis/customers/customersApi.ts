import { baseApi, companyPath } from '@/apis/client'
import { isUncertainWrite } from '@/errors/apiError'
import type { Page } from '@/types/api'
import type { ImportResult } from '@/services/data-import/importFile'
import type {
  CreateCustomerRequest, CustomerBalance, CustomerBody, CustomerDetail, CustomerListItem, CustomerListParams, CustomersSummary,
  UpdateCustomerRequest,
} from '@/types/customers'

type CustomerKey = { companyId: number; id: string }

const customerPath = ({ companyId, id }: CustomerKey) => companyPath(companyId, `/customers/${encodeURIComponent(id)}`)

/** The creation is not idempotent and is not retried: after a 504 repeating it may give a 409 (duplicate document). */
export const customersApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Only the parameters with a value are sent: the server decides the default values. */
    getCustomers: build.query<Page<CustomerListItem>, CustomerListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/customers'),
        params: Object.fromEntries(Object.entries(params).filter(([, value]) => value !== undefined && value !== '' && value !== 0)),
      }),
      providesTags: ['Customer'],
    }),
    getCustomersSummary: build.query<CustomersSummary, number>({
      query: (companyId) => companyPath(companyId, '/customers/summary'),
      providesTags: ['Customer'],
    }),
    /** Balance of up to 100 customers: customer-service does not know the invoices, so it is requested separately. */
    getCustomerBalances: build.query<CustomerBalance[], { companyId: number; customerIds: readonly string[] }>({
      query: ({ companyId, customerIds }) => ({
        url: companyPath(companyId, '/receivables/customer-balances'), params: { customerIds: customerIds.join(',') },
      }),
      providesTags: ['Receivable'],
    }),
    createCustomer: build.mutation<CustomerBody, { companyId: number; body: CreateCustomerRequest }>({
      query: ({ companyId, body }) => ({ url: companyPath(companyId, '/customers'), method: 'POST', body }),
      invalidatesTags: ['Customer'],
    }),
    /** Repeating it does not duplicate: the server skips the ones that already exist. With `validateOnly` it only checks. */
    importCustomers: build.mutation<ImportResult, { companyId: number; rows: CreateCustomerRequest[]; validateOnly: boolean }>({
      query: ({ companyId, ...body }) => ({ url: companyPath(companyId, '/customers/import'), method: 'POST', body }),
      invalidatesTags: (_result, _error, { validateOnly }) => (validateOnly ? [] : ['Customer']),
    }),
    getCustomer: build.query<CustomerDetail, CustomerKey>({
      query: customerPath,
      providesTags: ['Customer'],
    }),
    /** It is not retried: after a 504 it may have been saved, and repeating it would give a 409 because of the version. */
    updateCustomer: build.mutation<CustomerDetail, CustomerKey & { body: UpdateCustomerRequest }>({
      query: ({ body, ...key }) => ({ url: customerPath(key), method: 'PUT', body }),
      // A rejection changed nothing; after a 504 it may have changed.
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Customer']),
      // The record opens with what was saved, without showing the previous data for an instant.
      async onQueryStarted({ companyId, id }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(customersApi.util.updateQueryData('getCustomer', { companyId, id }, () => data))
        } catch {
          // The screen shows the error.
        }
      },
    }),
  }),
})

export const {
  useCreateCustomerMutation, useGetCustomerBalancesQuery, useGetCustomerQuery, useGetCustomersQuery, useGetCustomersSummaryQuery,
  useImportCustomersMutation, useLazyGetCustomerQuery, useLazyGetCustomersQuery, useUpdateCustomerMutation,
} = customersApi
