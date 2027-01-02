import { baseApi, companyPath } from '@/apis/client'
import { isUncertainWrite } from '@/errors/apiError'
import { toFormFieldErrors } from '@/errors/fieldPaths'
import type { Page } from '@/types/api'
import { withValue } from '@/apis/client/fileRequest'
import type { ImportResult } from '@/services/data-import/importFile'
import type {
  CreateProductRequest, CreateVariantsRequest, ProductDetail, ProductListItem, ProductListParams, ProductSummary, UpdateProductRequest,
} from '@/types/products'

type ProductKey = { companyId: number; id: string }

const productPath = ({ companyId, id }: ProductKey) => companyPath(companyId, `/products/${encodeURIComponent(id)}`)

/** Contract: docs/api/products.md (catalog-service). The writes are not retried: after a 504 they may have been saved. */
export const productsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Only the parameters with a value are sent: the server decides the default values. */
    getProducts: build.query<Page<ProductListItem>, ProductListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/products'),
        params: withValue(params),
      }),
      providesTags: ['Product'],
    }),
    getProductsSummary: build.query<ProductSummary, number>({
      query: (companyId) => companyPath(companyId, '/products/summary'),
      providesTags: ['Product'],
    }),
    createProduct: build.mutation<ProductDetail, { companyId: number; body: CreateProductRequest }>({
      query: ({ companyId, body }) => ({ url: companyPath(companyId, '/products'), method: 'POST', body }),
      transformErrorResponse: toFormFieldErrors,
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
    /** Returns the parent. */
    createProductVariants: build.mutation<ProductDetail, ProductKey & { body: CreateVariantsRequest }>({
      query: ({ body, ...key }) => ({ url: `${productPath(key)}/variants`, method: 'POST', body }),
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Product']),
    }),
    updateProduct: build.mutation<ProductDetail, ProductKey & { body: UpdateProductRequest }>({
      query: ({ body, ...key }) => ({ url: productPath(key), method: 'PUT', body }),
      transformErrorResponse: toFormFieldErrors,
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
  useCreateProductMutation, useCreateProductVariantsMutation, useGetProductQuery, useGetProductsQuery, useGetProductsSummaryQuery,
  useImportProductsMutation, useLazyGetProductQuery, useLazyGetProductsQuery, useUpdateProductMutation,
} = productsApi
