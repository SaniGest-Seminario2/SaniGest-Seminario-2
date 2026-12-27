import { baseApi, companyPath, isUncertainWrite } from '@/shared/api'
import { toFormFieldErrors } from '@/shared/forms/fieldPaths'
import type { CreateCreditNoteRequest, CreditNote } from '../model/creditNotes'
import type {
  CreateInvoiceRequest, InvoiceDetail, InvoiceListParams, InvoicesPage, InvoiceUsage, UpdateInvoiceRequest,
} from '../model/types'

type InvoiceKey = { companyId: number; id: string }

const invoicePath = ({ companyId, id }: InvoiceKey) => companyPath(companyId, `/invoices/${encodeURIComponent(id)}`)

/**
 * billing-service; contrato oficial en docs/invoice-api.md del backend (notas en ./contract.md). Las escrituras no se
 * reintentan solas: tras un 504 pudieron guardarse. El alta lleva `Idempotency-Key` para que repetirla no duplique.
 */
export const invoicesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Solo se envían los parámetros con valor: los valores por defecto los decide el servidor. */
    getInvoices: build.query<InvoicesPage, InvoiceListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/invoices'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0)),
      }),
      providesTags: ['Invoice'],
    }),
    getInvoice: build.query<InvoiceDetail, InvoiceKey>({
      query: invoicePath,
      providesTags: ['Invoice'],
    }),
    /** Facturas emitidas este mes y las que incluye el plan (`max: null` = sin límite). Exige `SALES_READ`. */
    getInvoiceUsage: build.query<InvoiceUsage, number>({
      query: (companyId) => companyPath(companyId, '/invoices/usage'),
      providesTags: ['Invoice', 'Subscription'],
    }),
    createInvoice: build.mutation<InvoiceDetail, { companyId: number; body: CreateInvoiceRequest; idempotencyKey: string }>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: companyPath(companyId, '/invoices'), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Invoice', 'Receivable', 'Product', 'Movement', 'CashSession']),
    }),
    /** Solo borradores: una factura `ISSUED` responde 409. */
    updateInvoice: build.mutation<InvoiceDetail, InvoiceKey & { body: UpdateInvoiceRequest }>({
      query: ({ body, ...key }) => ({ url: invoicePath(key), method: 'PUT', body }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Invoice', 'Receivable', 'Product', 'Movement', 'CashSession']),
      // La ficha se abre con lo guardado, sin mostrar un instante los datos anteriores.
      async onQueryStarted({ companyId, id }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(invoicesApi.util.updateQueryData('getInvoice', { companyId, id }, () => data))
        } catch {
          // El error lo muestra la pantalla.
        }
      },
    }),
    /** Solo rechazadas por la DGII (409 si no). Gasta otro e-NCF. */
    resendElectronicInvoice: build.mutation<InvoiceDetail, InvoiceKey>({
      query: (key) => ({ url: `${invoicePath(key)}/electronic/resend`, method: 'POST' }),
      invalidatesTags: ['Invoice', 'Receivable'],
    }),
    /** Notas de crédito de una factura, de la primera a la última. */
    getCreditNotes: build.query<CreditNote[], InvoiceKey>({
      query: (key) => `${invoicePath(key)}/credit-notes`,
      providesTags: ['Invoice'],
    }),
    /** Baja el saldo y, si lo supera, devuelve dinero; puede reponer existencias. 409 si la factura cambió. */
    createCreditNote: build.mutation<CreditNote, InvoiceKey & { body: CreateCreditNoteRequest; idempotencyKey: string }>({
      query: ({ body, idempotencyKey, ...key }) => ({
        url: `${invoicePath(key)}/credit-notes`, method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: (_result, error) =>
        (error && !isUncertainWrite(error) ? [] : ['Invoice', 'Receivable', 'Customer', 'Product', 'Movement', 'CashSession']),
    }),
    /** Solo rechazadas por la DGII (409 si no). Gasta otro e-NCF. */
    resendCreditNote: build.mutation<CreditNote, InvoiceKey & { creditNoteId: string }>({
      query: ({ companyId, creditNoteId }) => ({
        url: companyPath(companyId, `/invoices/credit-notes/${encodeURIComponent(creditNoteId)}/electronic/resend`), method: 'POST',
      }),
      invalidatesTags: ['Invoice'],
    }),
  }),
})

export const {
  useCreateCreditNoteMutation, useCreateInvoiceMutation, useGetCreditNotesQuery, useGetInvoiceQuery, useGetInvoicesQuery, useGetInvoiceUsageQuery, useLazyGetInvoiceQuery,
  useResendCreditNoteMutation, useResendElectronicInvoiceMutation, useUpdateInvoiceMutation,
} = invoicesApi
