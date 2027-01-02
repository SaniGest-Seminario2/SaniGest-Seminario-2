import { baseApi, companyPath } from '@/apis/client'
import type { FiscalSequences, FiscalSeries, SequenceRange, SimulatedResult, VoidRequest } from '@/types/fiscalSequences'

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
    /** Voids unused numbers. It cannot be undone. */
    voidFiscalRange: build.mutation<FiscalSequences, { companyId: number; series: FiscalSeries; body: VoidRequest }>({
      query: ({ companyId, series, body }) => ({
        url: companyPath(companyId, `/fiscal-sequences/${series}/voids`), method: 'POST', body,
      }),
      invalidatesTags: ['FiscalSequence'],
    }),
    /** Only a void rejected by the DGII (409 otherwise). */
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
