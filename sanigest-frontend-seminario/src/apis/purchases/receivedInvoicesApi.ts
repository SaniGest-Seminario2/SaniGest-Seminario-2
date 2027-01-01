import { baseApi, companyPath } from '@/apis/client'
import type { ReceivedInvoice, ReceivedInvoicesPage, ReceivedInvoicesParams, ReceivedResponse, SimulatedKind } from '@/types/receivedInvoices'

type ReceivedInvoiceKey = { companyId: number; id: string }
const receivedInvoicePath = ({ companyId, id }: ReceivedInvoiceKey) => companyPath(companyId, `/received-invoices/${encodeURIComponent(id)}`)
/** They say whether the issuer is a supplier and whether there is already a purchase: they change when those are registered. */
const PROVIDED = ['ReceivedInvoice', 'Purchase', 'Supplier'] as const

export const receivedInvoicesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getReceivedInvoices: build.query<ReceivedInvoicesPage, ReceivedInvoicesParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/received-invoices'),
        params: Object.fromEntries(Object.entries(params).filter(([, value]) => value !== undefined && value !== '' && value !== 0)),
      }),
      providesTags: PROVIDED,
    }),
    getReceivedInvoice: build.query<ReceivedInvoice, ReceivedInvoiceKey>({ query: receivedInvoicePath, providesTags: PROVIDED }),
    /** Approves or rejects, only once (409 if it was already answered). After an error it is read again: it may have been saved. */
    respondReceivedInvoice: build.mutation<ReceivedInvoice, ReceivedInvoiceKey & { body: ReceivedResponse }>({
      query: ({ body, ...key }) => ({ url: `${receivedInvoicePath(key)}/response`, method: 'POST', body }),
      invalidatesTags: ['ReceivedInvoice'],
    }),
    /** Development only. Without `supplierId`, someone who is not registered issues it. */
    simulateReceivedInvoice: build.mutation<ReceivedInvoice, { companyId: number; supplierId?: string; kind: SimulatedKind }>({
      query: ({ companyId, supplierId, kind }) => ({
        url: companyPath(companyId, '/received-invoices/simulation'), method: 'POST', body: { kind, ...(supplierId ? { supplierId } : {}) },
      }),
      invalidatesTags: ['ReceivedInvoice'],
    }),
  }),
})

export const {
  useGetReceivedInvoiceQuery, useGetReceivedInvoicesQuery, useRespondReceivedInvoiceMutation, useSimulateReceivedInvoiceMutation,
} = receivedInvoicesApi
