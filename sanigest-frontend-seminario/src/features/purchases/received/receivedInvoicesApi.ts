import { baseApi, companyPath } from '@/shared/api'
import type { ReceivedInvoice, ReceivedInvoicesPage, ReceivedInvoicesParams, ReceivedResponse, SimulatedKind } from './types'

type Key = { companyId: number; id: string }
const path = ({ companyId, id }: Key) => companyPath(companyId, `/received-invoices/${encodeURIComponent(id)}`)
/** Dicen si el emisor es proveedor y si ya hay una compra: cambian al registrarlos. */
const PROVIDED = ['ReceivedInvoice', 'Purchase', 'Supplier'] as const

export const receivedInvoicesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getReceivedInvoices: build.query<ReceivedInvoicesPage, ReceivedInvoicesParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/received-invoices'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0)),
      }),
      providesTags: PROVIDED,
    }),
    getReceivedInvoice: build.query<ReceivedInvoice, Key>({ query: path, providesTags: PROVIDED }),
    /** Aprueba o rechaza, una sola vez (409 si ya se respondió). Tras un error se vuelve a leer: pudo guardarse. */
    respondReceivedInvoice: build.mutation<ReceivedInvoice, Key & { body: ReceivedResponse }>({
      query: ({ body, ...key }) => ({ url: `${path(key)}/response`, method: 'POST', body }),
      invalidatesTags: ['ReceivedInvoice'],
    }),
    /** Solo desarrollo. Sin `supplierId`, la emite alguien que no está registrado. */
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
