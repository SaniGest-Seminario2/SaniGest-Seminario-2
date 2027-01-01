import { baseApi, companyPath } from '@/apis/client'
import type { Page } from '@/types/api'
import { fileRequest, toSaveResult, withValue } from '@/apis/client/fileRequest'
import { toFormFieldErrors } from '@/errors/fieldPaths'
import { locale } from '@/shared/i18n'
import type { AdjustStockRequest, StockAdjustment } from '@/services/inventory/stockAdjustments'
import type { KardexPage, KardexParams, RevalueStockRequest, StockMovement, StockRevaluation } from '@/types/inventory'

type ProductKey = { companyId: number; id: string }

const productPath = ({ companyId, id }: ProductKey) => companyPath(companyId, `/products/${encodeURIComponent(id)}`)

/** Stock movements, kardex, adjustments and revaluations of a product (catalog-service). The writes are not retried on their own. */
export const stockApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** The stock changes with purchases and invoices, asynchronously: the screen always requests it on opening. */
    getStockMovements: build.query<Page<StockMovement>, ProductKey & { page: number; size: number }>({
      query: ({ page, size, ...key }) => ({ url: `${productPath(key)}/stock-movements`, params: { page, size } }),
      providesTags: ['Product'],
    }),
    /** Asynchronous like the stock movements, and with the same permission; the costs are `null` for whoever cannot see them. */
    getKardex: build.query<KardexPage, KardexParams & { page: number; size: number }>({
      query: ({ companyId, id, ...params }) => ({ url: `${productPath({ companyId, id })}/kardex`, params: withValue(params) }),
      providesTags: ['Product'],
    }),
    /** CSV of the whole filter, built by the server in the screen's language. 400 if it exceeds the maximum rows. */
    exportKardex: build.mutation<null, KardexParams>({
      queryFn: async ({ companyId, id, ...params }, _api, _extra, baseQuery) => toSaveResult(await baseQuery(
        fileRequest(`${productPath({ companyId, id })}/kardex/export`, { ...withValue(params), language: locale })), 'kardex.csv'),
    }),
    /** With the same key it is not recorded twice. */
    revalueStock: build.mutation<StockRevaluation, { companyId: number; body: RevalueStockRequest; idempotencyKey: string }>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: companyPath(companyId, '/inventory/revaluations'), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      invalidatesTags: ['Product'],
    }),
    /** With the same key it is not recorded twice. A rejection is usually because the stock changed: it is read again. */
    adjustStock: build.mutation<StockAdjustment, { companyId: number; body: AdjustStockRequest; idempotencyKey: string }>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: companyPath(companyId, '/products/stock-adjustments'), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: ['Product'],
    }),
  }),
})

export const { useAdjustStockMutation, useExportKardexMutation, useGetKardexQuery, useGetStockMovementsQuery, useRevalueStockMutation } = stockApi
