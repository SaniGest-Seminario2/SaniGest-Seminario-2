import { baseApi, companyPath, isUncertainWrite } from '@/shared/api'
import type {
  CreatePaymentRequest, CreatePaymentResponse, ReceivableDetail, ReceivableListParams, ReceivablesPage,
} from '../model/types'

type ReceivableKey = { companyId: number; invoiceId: string }

/**
 * Cuentas por cobrar y cobros; contrato propuesto en ./contract.md (aún sin backend). El cobro lleva
 * `Idempotency-Key`: repetirlo tras un 504 no lo duplica. No se reintenta solo.
 */
export const receivablesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Solo se envían los parámetros con valor: los valores por defecto los decide el servidor. */
    getReceivables: build.query<ReceivablesPage, ReceivableListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/receivables'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0 && v !== false)),
      }),
      providesTags: ['Receivable'],
    }),
    getReceivable: build.query<ReceivableDetail, ReceivableKey>({
      query: ({ companyId, invoiceId }) => companyPath(companyId, `/receivables/${encodeURIComponent(invoiceId)}`),
      providesTags: ['Receivable'],
    }),
    /**
     * Tras el cobro cambian la cuenta, la ficha de la factura (`balance`, `paymentStatus`) y el saldo del cliente. Un
     * rechazo no cambió nada; tras un 504 pudo registrarse.
     */
    createPayment: build.mutation<CreatePaymentResponse, ReceivableKey & { body: CreatePaymentRequest; idempotencyKey: string }>({
      query: ({ companyId, invoiceId, body, idempotencyKey }) => ({
        url: companyPath(companyId, `/invoices/${encodeURIComponent(invoiceId)}/payments`),
        method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Receivable', 'Invoice', 'Customer']),
    }),
  }),
})

export const { useCreatePaymentMutation, useGetReceivableQuery, useGetReceivablesQuery } = receivablesApi
