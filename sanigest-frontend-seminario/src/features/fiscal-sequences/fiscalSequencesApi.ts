import { baseApi, companyPath } from '@/shared/api'
import type { FiscalSequences, FiscalSeries, SequenceRange, SimulatedResult } from './types'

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
    setSimulatedResult: build.mutation<FiscalSequences, { companyId: number; result: SimulatedResult }>({
      query: ({ companyId, result }) => ({
        url: companyPath(companyId, '/fiscal-sequences/simulation'), method: 'PUT', body: { result },
      }),
      invalidatesTags: ['FiscalSequence'],
    }),
  }),
})

export const { useGetFiscalSequencesQuery, useSetFiscalSequenceMutation, useSetSimulatedResultMutation } = fiscalSequencesApi
