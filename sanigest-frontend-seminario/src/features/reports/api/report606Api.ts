import { baseApi, companyPath } from '@/shared/api'
import type { File606, Params606, Report606 } from '../model/report606'

export const report606Api = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getReport606: build.query<Report606, Params606>({
      query: ({ companyId, month }) => ({ url: companyPath(companyId, '/reports/606'), params: { month } }),
      providesTags: ['Purchase', 'Payable', 'Supplier'],
    }),
    /** El TXT lo escribe el servidor con lo que hay en ese momento: no se guarda en caché. */
    getFile606: build.query<File606, Params606>({
      query: ({ companyId, month }) => ({ url: companyPath(companyId, '/reports/606/file'), params: { month } }),
      keepUnusedDataFor: 0,
    }),
  }),
})

export const { useGetReport606Query, useLazyGetFile606Query } = report606Api
