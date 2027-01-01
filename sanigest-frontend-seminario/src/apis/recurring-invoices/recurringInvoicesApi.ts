import { baseApi, companyPath } from '@/apis/client'
import { isUncertainWrite } from '@/errors/apiError'
import { toFormFieldErrors } from '@/errors/fieldPaths'
import type {
  CreateRecurringRequest, RecurringDetail, RecurringListParams, RecurringPage, UpdateRecurringRequest,
} from '@/types/recurringInvoices'

type RecurringKey = { companyId: number; id: string }

const recordPath = ({ companyId, id }: RecurringKey) => companyPath(companyId, `/recurring-invoices/${encodeURIComponent(id)}`)

/** billing-service (the backend's docs/recurring-invoice-api.md). The writes are not retried on their own. */
export const recurringInvoicesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getRecurringInvoices: build.query<RecurringPage, RecurringListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/recurring-invoices'),
        params: Object.fromEntries(Object.entries(params).filter(([, value]) => value !== undefined && value !== '' && value !== 0)),
      }),
      providesTags: ['RecurringInvoice'],
    }),
    getRecurringInvoice: build.query<RecurringDetail, RecurringKey>({ query: recordPath, providesTags: ['RecurringInvoice'] }),
    createRecurringInvoice: build.mutation<RecurringDetail, { companyId: number; body: CreateRecurringRequest; idempotencyKey: string }>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: companyPath(companyId, '/recurring-invoices'), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['RecurringInvoice']),
    }),
    updateRecurringInvoice: build.mutation<RecurringDetail, RecurringKey & { body: UpdateRecurringRequest }>({
      query: ({ body, ...key }) => ({ url: recordPath(key), method: 'PUT', body }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['RecurringInvoice']),
    }),
    /** Pauses or resumes. It also refreshes after a 409: someone changed it. */
    changeRecurringInvoiceStatus: build.mutation<RecurringDetail, RecurringKey & { version: number; status: 'ACTIVE' | 'PAUSED' }>({
      query: ({ version, status, ...key }) => ({ url: `${recordPath(key)}/status`, method: 'PUT', body: { status, version } }),
      invalidatesTags: ['RecurringInvoice'],
    }),
  }),
})

export const {
  useChangeRecurringInvoiceStatusMutation, useCreateRecurringInvoiceMutation, useGetRecurringInvoiceQuery,
  useGetRecurringInvoicesQuery, useLazyGetRecurringInvoiceQuery, useUpdateRecurringInvoiceMutation,
} = recurringInvoicesApi
