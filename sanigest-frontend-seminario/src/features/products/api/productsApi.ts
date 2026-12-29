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

/** Contrato: docs/api/products.md (catalog-service). Las escrituras no se reintentan: tras un 504 pudieron guardarse. */
export const productsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Solo se envían los parámetros con valor: los valores por defecto los decide el servidor. */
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
    /** Repetirla no duplica: el servidor omite los que ya existen. Con `validateOnly` solo comprueba. */
    importProducts: build.mutation<ImportResult, { companyId: number; rows: CreateProductRequest[]; validateOnly: boolean }>({
      query: ({ companyId, ...body }) => ({ url: companyPath(companyId, '/products/import'), method: 'POST', body }),
      invalidatesTags: (_result, _error, { validateOnly }) => (validateOnly ? [] : ['Product']),
    }),
    getProduct: build.query<ProductDetail, ProductKey>({
      query: productPath,
      providesTags: ['Product'],
    }),
    /** Las existencias cambian con compras y facturas, de forma asíncrona: la pantalla la pide siempre al abrirse. */
    getStockMovements: build.query<Page<StockMovement>, ProductKey & { page: number; size: number }>({
      query: ({ page, size, ...key }) => ({ url: `${productPath(key)}/stock-movements`, params: { page, size } }),
      providesTags: ['Product'],
    }),
    /** Con la misma clave no se registra dos veces. Un rechazo suele ser porque las existencias cambiaron: se releen. */
    adjustStock: build.mutation<StockAdjustment, { companyId: number; body: AdjustStockRequest; idempotencyKey: string }>({
      query: ({ companyId, body, idempotencyKey }) => ({
        url: companyPath(companyId, '/products/stock-adjustments'), method: 'POST', body, headers: { 'Idempotency-Key': idempotencyKey },
      }),
      transformErrorResponse: toFormFieldErrors,
      invalidatesTags: ['Product'],
    }),
    updateProduct: build.mutation<ProductDetail, ProductKey & { body: UpdateProductRequest }>({
      query: ({ body, ...key }) => ({ url: productPath(key), method: 'PUT', body }),
      // Un rechazo no cambió nada; tras un 504 sí pudo cambiar.
      invalidatesTags: (_result, error) => (error && !isUncertainWrite(error) ? [] : ['Product']),
      // La ficha se abre con lo guardado, sin mostrar un instante los datos anteriores.
      async onQueryStarted({ companyId, id }, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(productsApi.util.updateQueryData('getProduct', { companyId, id }, () => data))
        } catch {
          // El error lo muestra la pantalla.
        }
      },
    }),
  }),
})

export const {
  useAdjustStockMutation, useCreateProductMutation, useGetProductQuery, useGetProductsQuery, useGetProductsSummaryQuery, useGetStockMovementsQuery,
  useImportProductsMutation, useLazyGetProductQuery, useLazyGetProductsQuery, useUpdateProductMutation,
} = productsApi
