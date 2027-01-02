import type { StockTransfer, StockTransferStatus, TransferAction, TransferDraft } from '@/types/inventory'
import { baseApi, companyPath } from '@/apis/client'
import type { Page } from '@/types/api'
import { toFormFieldErrors } from '@/errors/fieldPaths'

const transfersPath = (companyId: number, rest = '') => companyPath(companyId, `/inventory/transfers${rest}`)

/** Transfers between warehouses (catalog-service). Each action moves stock, and a rejected one means that something changed. */
export const transfersApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getTransfers: build.query<Page<StockTransfer>, { companyId: number; status?: StockTransferStatus; page: number; size: number }>({
      query: ({ companyId, status, page, size }) => ({ url: transfersPath(companyId), params: { page, size, ...(status && { status }) } }),
      providesTags: ['StockTransfer'],
    }),
    getTransfer: build.query<StockTransfer, { companyId: number; id: string }>({
      query: ({ companyId, id }) => transfersPath(companyId, `/${id}`),
      providesTags: ['StockTransfer'],
    }),
    createTransfer: build.mutation<StockTransfer, { companyId: number; body: TransferDraft; idempotencyKey: string }>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: transfersPath(companyId), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: ['StockTransfer'],
    }),
    updateTransfer: build.mutation<StockTransfer, { companyId: number; id: string; body: TransferDraft & { version: number } }>({
      query: ({ companyId, id, body }) => ({ url: transfersPath(companyId, `/${id}`), method: 'PUT', body }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: ['StockTransfer'],
    }),
    actOnTransfer: build.mutation<StockTransfer, { companyId: number; id: string; idempotencyKey: string } & TransferAction>({
      query: ({ companyId, id, action, body, idempotencyKey }) => ({
        url: transfersPath(companyId, `/${id}/${action}`), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: ['StockTransfer', 'Product'],
    }),
  }),
})

export const {
  useActOnTransferMutation, useCreateTransferMutation, useGetTransferQuery, useGetTransfersQuery, useUpdateTransferMutation,
} = transfersApi
