import { baseApi, companyPath, type Page, type Schemas } from '@/shared/api'
import { toFormFieldErrors } from '@/shared/forms/fieldPaths'

export type StockTransfer = Schemas['StockTransferBody']
export type StockTransferLine = Schemas['StockTransferLineBody']
export type StockTransferStatus = StockTransfer['status']
/** `serials`: of a product that has them, one for each unit. A draft may lack them. */
export type TransferQuantity = { productId: string; quantity: string; serials?: string[] }
/** Without the `lot` of a line, what expires first. */
export type TransferDraft = { fromWarehouseId: string; toWarehouseId: string; notes?: string; lines: (TransferQuantity & { lot?: string })[] }
/** `version`: that of the transfer whoever does it is seeing. */
export type TransferAction =
  | { action: 'send' | 'cancel'; body: { version: number } }
  | { action: 'receive'; body: { version: number; lines: TransferQuantity[] } }
  | { action: 'close'; body: { version: number; reason: string } }

const path = (companyId: number, rest = '') => companyPath(companyId, `/inventory/transfers${rest}`)

/** Transfers between warehouses (catalog-service). Each action moves stock, and a rejected one means that something changed. */
export const transfersApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getTransfers: build.query<Page<StockTransfer>, { companyId: number; status?: StockTransferStatus; page: number; size: number }>({
      query: ({ companyId, status, page, size }) => ({ url: path(companyId), params: { page, size, ...(status && { status }) } }),
      providesTags: ['StockTransfer'],
    }),
    getTransfer: build.query<StockTransfer, { companyId: number; id: string }>({
      query: ({ companyId, id }) => path(companyId, `/${id}`),
      providesTags: ['StockTransfer'],
    }),
    createTransfer: build.mutation<StockTransfer, { companyId: number; body: TransferDraft; idempotencyKey: string }>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: path(companyId), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: ['StockTransfer'],
    }),
    updateTransfer: build.mutation<StockTransfer, { companyId: number; id: string; body: TransferDraft & { version: number } }>({
      query: ({ companyId, id, body }) => ({ url: path(companyId, `/${id}`), method: 'PUT', body }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: ['StockTransfer'],
    }),
    actOnTransfer: build.mutation<StockTransfer, { companyId: number; id: string; idempotencyKey: string } & TransferAction>({
      query: ({ companyId, id, action, body, idempotencyKey }) => ({
        url: path(companyId, `/${id}/${action}`), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: ['StockTransfer', 'Product'],
    }),
  }),
})

export const {
  useActOnTransferMutation, useCreateTransferMutation, useGetTransferQuery, useGetTransfersQuery, useUpdateTransferMutation,
} = transfersApi
