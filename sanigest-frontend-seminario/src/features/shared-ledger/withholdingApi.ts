import { baseApi, companyPath } from '@/shared/api'
import type { WithholdingRate } from './model/withholding'

/** Tasas de retención con su vigencia; exige `PAYABLES_READ`. Cambian con la ley: basta la caché de la sesión. */
export const withholdingApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getWithholdingRates: build.query<WithholdingRate[], { companyId: number }>({
      query: ({ companyId }) => companyPath(companyId, '/withholding-rates'),
    }),
  }),
})

export const { useGetWithholdingRatesQuery } = withholdingApi
