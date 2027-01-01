import type { Warehouse, WarehouseInput } from '@/types/warehouses'
import { baseApi, companyPath } from '@/apis/client'
import { filled } from '@/apis/client/files'

/** The company's warehouses (catalog-service). The documents choose one. */
export const warehousesApi = baseApi.injectEndpoints({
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
  }),
})

export const { useCreateWarehouseMutation, useGetWarehousesQuery, useUpdateWarehouseMutation } = warehousesApi
