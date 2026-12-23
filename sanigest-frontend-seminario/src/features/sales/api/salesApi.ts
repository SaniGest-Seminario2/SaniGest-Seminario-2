import { baseApi, companyPath } from '@/shared/api'
import type { Sale, SalesListParams, SalesPage } from '../model/types'

/**
 * Ventas de billing-service: `GET /companies/{id}/sales` y `/sales/{invoiceId}` (docs/sale-api.md del backend; notas en ./contract.md). Son facturas emitidas:
 * comparten la etiqueta `Invoice`, así que emitir una factura o registrar un cobro refresca el listado.
 */
export const salesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Solo se envían los parámetros con valor: los valores por defecto los decide el servidor. */
    getSales: build.query<SalesPage, SalesListParams>({
      query: ({ companyId, ...params }) => ({
        url: companyPath(companyId, '/sales'),
        params: Object.fromEntries(Object.entries(params).filter(([, v]) => v !== undefined && v !== '' && v !== 0)),
      }),
      providesTags: ['Invoice'],
    }),
    /** Una venta (404 si no existe, es borrador o es de otra empresa). */
    getSale: build.query<Sale, { companyId: number; invoiceId: string }>({
      query: ({ companyId, invoiceId }) => companyPath(companyId, `/sales/${encodeURIComponent(invoiceId)}`),
      providesTags: ['Invoice'],
    }),
  }),
})

export const { useGetSaleQuery, useGetSalesQuery } = salesApi
