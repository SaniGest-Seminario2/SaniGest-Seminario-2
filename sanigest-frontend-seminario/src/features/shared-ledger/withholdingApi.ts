import { baseApi, companyPath } from '@/shared/api'
import type { WithholdingRate } from './model/withholding'

/** Withholding rates with their validity; it requires `PAYABLES_READ`. They change with the law: the session's cache is enough. */
export const withholdingApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getWithholdingRates: build.query<WithholdingRate[], { companyId: number }>({
      query: ({ companyId }) => companyPath(companyId, '/withholding-rates'),
    }),
  }),
})

export const { useGetWithholdingRatesQuery } = withholdingApi
