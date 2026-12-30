import { baseApi, companyPath, isUncertainWrite, type Page } from '@/shared/api'
import { toFormFieldErrors } from '@/shared/forms/fieldPaths'
import type { ImportResult } from '@/features/data-import/model/importer'
import type { AdjustStockRequest, StockAdjustment } from '../model/adjustments'
import type {
  CreateProductRequest, ProductDetail, ProductListItem, ProductListParams, ProductSummary, StockMovement,
  UpdateProductRequest,
} from '../model/types'

type ProductKey = { companyId: number; id: string }

const productPath = ({ companyId, id }: ProductKey) => companyPath(companyId, `/products/${encodeURIComponent(id)}`)

/** Contract: docs/api/products.md (catalog-service). The writes are not retried: after a 504 they may have been saved. */
export const productsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Only the parameters with a value are sent: the server decides the default values. */
    getProducts: build.query<Page<ProductListItem>, ProductListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/products'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0)),
      }),
      providesTags: ['Product'],
    }),
    getProductsSummary: build.query<ProductSummary, number>({
      query: (companyId) => companyPath(companyId, '/products/summary'),
      providesTags: ['Product'],
    }),
    createProduct: build.mutation<ProductDetail, { companyId: number; body: CreateProductRequest }>({
      query: ({ companyId, body }) => ({ url: companyPath(companyId, '/products'), method: 'POST', body }),
      invalidatesTags: ['Product'],
    }),
    /** Repeating it does not duplicate: the server skips the ones that already exist. With `validateOnly` it only checks. */
    importProducts: build.mutation<ImportResult, { companyId: number; rows: CreateProductRequest[]; validateOnly: boolean }>({
      query: ({ companyId, ...body }) => ({ url: companyPath(companyId, '/products/import'), method: 'POST', body }),
      invalidatesTags: (_result, _error, { validateOnly }) => (validateOnly ? [] : ['Product']),
    }),
    getProduct: build.query<ProductDetail, ProductKey>({
      query: productPath,
      providesTags: ['Product'],
    }),
    /** The stock changes with purchases and invoices, asynchronously: the screen always requests it on opening. */
    getStockMovements: build.query<Page<StockMovement>, ProductKey & { page: number; size: number }>({
      query: ({ page, size, ...key }) => ({ url: `${productPath(key)}/stock-movements`, params: { page, size } }),
      providesTags: ['Product'],
    }),
    /** With the same key it is not recorded twice. A rejection is usually because the stock changed: it is read again. */
    adjustStock: build.mutation<StockAdjustment, { companyId: number; body: AdjustStockRequest; idempotencyKey: string }>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: companyPath(companyId, '/products/stock-adjustments'), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: ['Product'],
    }),
    updateProduct: build.mutation<ProductDetail, ProductKey & { body: UpdateProductRequest }>({
      query: ({ body, ...key }) => ({ url: productPath(key), method: 'PUT', body }),
      // A rejection changed nothing; after a 504 it may have changed.
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Product']),
      // The record opens with what was saved, without showing the previous data for an instant.
      async onQueryStarted({ companyId, id }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(productsApi.util.updateQueryData('getProduct', { companyId, id }, () => data))
        } catch {
          // The screen shows the error.
        }
      },
    }),
  }),
})

export const {
  useAdjustStockMutation, useCreateProductMutation, useGetProductQuery, useGetProductsQuery, useGetProductsSummaryQuery, useGetStockMovementsQuery,
  useImportProductsMutation, useLazyGetProductQuery, useLazyGetProductsQuery, useUpdateProductMutation,
} = productsApi
