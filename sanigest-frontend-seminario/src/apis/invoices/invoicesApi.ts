import { baseApi, companyPath } from '@/apis/client'
import { isUncertainWrite } from '@/errors/apiError'
import { toFormFieldErrors } from '@/errors/fieldPaths'
import type { CreateCreditNoteRequest, CreditNote } from '@/services/invoices/creditNotes'
import type {
  CreateInvoiceRequest, CustomerPrice, CustomerPricesQuery, InvoiceDetail, InvoiceListParams, InvoicesPage, UpdateInvoiceRequest,
} from '@/types/invoices'

type InvoiceKey = { companyId: number; id: string }

const invoicePath = ({ companyId, id }: InvoiceKey) => companyPath(companyId, `/invoices/${encodeURIComponent(id)}`)

/**
 * billing-service's invoices. The writes are
 * not retried on their own: after a 504 they may have been saved. The creation carries an `Idempotency-Key` so that
 * repeating it does not duplicate.
 */
export const invoicesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Only the parameters with a value are sent: the server decides the default values. */
    getInvoices: build.query<InvoicesPage, InvoiceListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/invoices'),
        params: Object.fromEntries(Object.entries(params).filter(([, value]) => value !== undefined && value !== '' && value !== 0)),
      }),
      providesTags: ['Invoice'],
    }),
    /** An item that does not come has its own price. The server decides it again when saving. */
    getCustomerPrices: build.query<CustomerPrice[], CustomerPricesQuery>({
      query: ({ companyId, ...body }) => ({ url: companyPath(companyId, '/invoices/prices'), method: 'POST', body }),
      providesTags: ['PriceList', 'Customer', 'Product'],
    }),
    getInvoice: build.query<InvoiceDetail, InvoiceKey>({
      query: invoicePath,
      providesTags: ['Invoice'],
    }),
    createInvoice: build.mutation<InvoiceDetail, { companyId: number; body: CreateInvoiceRequest; idempotencyKey: string }>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: companyPath(companyId, '/invoices'), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Invoice', 'Receivable', 'Product', 'Movement', 'CashSession']),
    }),
    /** Drafts only: an `ISSUED` invoice answers 409. */
    updateInvoice: build.mutation<InvoiceDetail, InvoiceKey & { body: UpdateInvoiceRequest }>({
      query: ({ body, ...key }) => ({ url: invoicePath(key), method: 'PUT', body }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Invoice', 'Receivable', 'Product', 'Movement', 'CashSession']),
      // The record opens with what was saved, without showing the previous data for an instant.
      async onQueryStarted({ companyId, id }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(invoicesApi.util.updateQueryData('getInvoice', { companyId, id }, () => data))
        } catch {
          // The screen shows the error.
        }
      },
    }),
    /** Only those rejected by the DGII (409 otherwise). It uses up another e-NCF. */
    resendElectronicInvoice: build.mutation<InvoiceDetail, InvoiceKey>({
      query: (key) => ({ url: `${invoicePath(key)}/electronic/resend`, method: 'POST' }),
      invalidatesTags: ['Invoice', 'Receivable'],
    }),
    /** An invoice's credit notes, from first to last. */
    getCreditNotes: build.query<CreditNote[], InvoiceKey>({
      query: (key) => `${invoicePath(key)}/credit-notes`,
      providesTags: ['Invoice'],
    }),
    /** Lowers the balance and, if it exceeds it, returns money; it can restock. 409 if the invoice changed. */
    createCreditNote: build.mutation<CreditNote, InvoiceKey & { body: CreateCreditNoteRequest; idempotencyKey: string }>({
      query: ({ body, idempotencyKey, ...key }) => ({
        url: `${invoicePath(key)}/credit-notes`, method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) =>
        (error && !isUncertainWrite(error) ? [] : ['Invoice', 'Receivable', 'Customer', 'Product', 'Movement', 'CashSession']),
    }),
    /** Only those rejected by the DGII (409 otherwise). It uses up another e-NCF. */
    resendCreditNote: build.mutation<CreditNote, InvoiceKey & { creditNoteId: string }>({
      query: ({ companyId, creditNoteId }) => ({
        url: companyPath(companyId, `/invoices/credit-notes/${encodeURIComponent(creditNoteId)}/electronic/resend`), method: 'POST',
      }),
      invalidatesTags: ['Invoice'],
    }),
  }),
})

export const {
  useCreateCreditNoteMutation, useCreateInvoiceMutation, useGetCreditNotesQuery, useGetCustomerPricesQuery, useGetInvoiceQuery, useGetInvoicesQuery, useLazyGetInvoiceQuery,
  useResendCreditNoteMutation, useResendElectronicInvoiceMutation, useUpdateInvoiceMutation,
} = invoicesApi
