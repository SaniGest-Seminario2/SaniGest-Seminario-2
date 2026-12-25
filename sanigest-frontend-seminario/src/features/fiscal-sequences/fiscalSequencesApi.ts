import { baseApi, companyPath } from '@/shared/api'
import type { FiscalSequences, FiscalSeries, SequenceRange, SimulatedResult, VoidRequest } from './types'

export const fiscalSequencesApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getFiscalSequences: build.query<FiscalSequences, number>({
      query: (companyId) => companyPath(companyId, '/fiscal-sequences'),
      providesTags: ['FiscalSequence'],
    }),
    setFiscalSequence: build.mutation<FiscalSequences, { companyId: number; series: FiscalSeries; range: SequenceRange }>({
      query: ({ companyId, series, range }) => ({
        url: companyPath(companyId, `/fiscal-sequences/${series}`), method: 'PUT', body: range,
      }),
      invalidatesTags: ['FiscalSequence'],
    }),
    /** Anula números sin usar. No se deshace. */
    voidFiscalRange: build.mutation<FiscalSequences, { companyId: number; series: FiscalSeries; body: VoidRequest }>({
      query: ({ companyId, series, body }) => ({
        url: companyPath(companyId, `/fiscal-sequences/${series}/voids`), method: 'POST', body,
      }),
      invalidatesTags: ['FiscalSequence'],
    }),
    /** Solo una anulación rechazada por la DGII (409 si no). */
    resendFiscalVoid: build.mutation<FiscalSequences, { companyId: number; id: string }>({
      query: ({ companyId, id }) => ({
        url: companyPath(companyId, `/fiscal-sequences/voids/${encodeURIComponent(id)}/resend`), method: 'POST',
      }),
      invalidatesTags: ['FiscalSequence'],
    }),
    setSimulatedResult: build.mutation<FiscalSequences, { companyId: number; result: SimulatedResult }>({
      query: ({ companyId, result }) => ({
        url: companyPath(companyId, '/fiscal-sequences/simulation'), method: 'PUT', body: { result },
      }),
      invalidatesTags: ['FiscalSequence'],
    }),
  }),
})

export const {
  useGetFiscalSequencesQuery, useResendFiscalVoidMutation, useSetFiscalSequenceMutation, useSetSimulatedResultMutation,
  useVoidFiscalRangeMutation,
} = fiscalSequencesApi
