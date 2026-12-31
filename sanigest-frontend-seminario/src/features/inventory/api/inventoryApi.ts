import { baseApi, companyPath, type Page, type Schemas } from '@/shared/api'
import type { StockStatus } from '@/features/products/model/types'

export type Warehouse = Schemas['WarehouseBody']
export type StockLevel = Schemas['StockLevelBody']
export type StockLot = Schemas['StockLotBody']
export type StockSerial = Schemas['StockSerialBody']
/** Page size when all the lots or serial numbers of a product are needed: the maximum. */
export const LOTS_TO_CHOOSE = 100
export type StockLotParams = {
  companyId: number
  warehouseId?: string
  productId?: string
  /** Lot, name, SKU or barcode. */
  query?: string
  /** Last date, included: those that do not expire are left out. */
  expiresUntil?: string
  page?: number
  size?: number
}
export type StockSerialParams = Omit<StockLotParams, 'expiresUntil'> & { status?: StockSerial['status'] }
export type StockLevelParams = {
  companyId: number
  warehouseId?: string
  productId?: string
  /** Name, SKU or barcode. */
  query?: string
  stockStatus?: StockStatus
  /** Also, with 0, the products that have never been in the warehouse. */
  allProducts?: boolean
  page?: number
  size?: number
}
export type WarehouseInput = { code: string; name: string; address: string }
export type StockLimitsInput = { minStock: string; maxStock: string; location: string }

const filled = (values: object) => Object.fromEntries(Object.entries(values).filter(([, v]) => v !== undefined && v !== ''))

/** Warehouses and stock by warehouse (catalog-service). The levels change with the same things as the products: same tag. */
export const inventoryApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getWarehouses: build.query<Warehouse[], number>({
      query: (companyId) => companyPath(companyId, '/warehouses'),
      providesTags: ['Warehouse'],
    }),
    createWarehouse: build.mutation<Warehouse, { companyId: number; body: WarehouseInput }>({
      query: ({ companyId, body }) => ({ url: companyPath(companyId, '/warehouses'), method: 'POST', body: filled(body) }),
      invalidatesTags: ['Warehouse'],
    }),
    updateWarehouse: build.mutation<Warehouse, {
      companyId: number; id: string; body: WarehouseInput & { active: boolean; isDefault: boolean; version: number }
    }>({
      query: ({ companyId, id, body }) => ({ url: companyPath(companyId, `/warehouses/${id}`), method: 'PUT', body: filled(body) }),
      invalidatesTags: ['Warehouse'],
    }),
    getStockLevels: build.query<Page<StockLevel>, StockLevelParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/inventory/levels'), params: filled(params) }),
      providesTags: ['Product'],
    }),
    /** By expiry date. */
    getStockLots: build.query<Page<StockLot>, StockLotParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/inventory/lots'), params: filled(params) }),
      providesTags: ['Product'],
    }),
    /** By product and serial number, also those that are no longer there. */
    getStockSerials: build.query<Page<StockSerial>, StockSerialParams>({
      query: ({ companyId, ...params }) => ({ url: companyPath(companyId, '/inventory/serials'), params: filled(params) }),
      providesTags: ['Product'],
    }),
    /** All the ones in stock in a warehouse, to count them. */
    getSerialsToCount: build.query<string[], { companyId: number; productId: string; warehouseId: string }>({
      async queryFn({ companyId, ...params }, _api, _options, request) {
        const serials: string[] = []
        for (let page = 0, pages = 1; page < pages; page++) {
          const { data, error } = await request({
            url: companyPath(companyId, '/inventory/serials'), params: filled({ ...params, status: 'IN_STOCK', page, size: LOTS_TO_CHOOSE }),
          })
          if (error) return { error }
          const result = data as Page<StockSerial>
          pages = result.totalPages
          serials.push(...result.items.map((s) => s.serial))
        }
        return { data: serials }
      },
      providesTags: ['Product'],
    }),
    updateStockLevel: build.mutation<StockLevel, {
      companyId: number; productId: string; warehouseId: string; body: StockLimitsInput & { version: number }
    }>({
      query: ({ companyId, productId, warehouseId, body }) => ({
        url: companyPath(companyId, `/inventory/levels/${productId}/${warehouseId}`), method: 'PUT', body: filled(body),
      }),
      invalidatesTags: ['Product'],
    }),
  }),
})

export const {
  useCreateWarehouseMutation, useGetStockLevelsQuery, useGetSerialsToCountQuery, useGetStockLotsQuery, useGetStockSerialsQuery,
  useLazyGetStockSerialsQuery, useGetWarehousesQuery, useUpdateStockLevelMutation, useUpdateWarehouseMutation,
} = inventoryApi
