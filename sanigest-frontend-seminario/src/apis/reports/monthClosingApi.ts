import { baseApi, companyPath } from '@/apis/client'
import type { MonthClosing } from '@/services/reports/monthClosing'

/** Month close (the backend's docs/month-close.md). */
export const monthClosingApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getMonthClosing: build.query<MonthClosing, { companyId: number }>({
      query: ({ companyId }) => companyPath(companyId, '/month-closing'),
      providesTags: ['MonthClosing'],
    }),
    // Also after an error: a 409 or a 504 mean that what is shown may not be the current state.
    closeMonth: build.mutation<MonthClosing, { companyId: number; month: string }>({
      query: ({ companyId, month }) => ({ url: companyPath(companyId, '/month-closing/close'), method: 'POST', body: { month } }),
      invalidatesTags: ['MonthClosing'],
    }),
    reopenMonth: build.mutation<MonthClosing, { companyId: number; month: string; reason: string }>({
      query: ({ companyId, ...body }) => ({ url: companyPath(companyId, '/month-closing/reopen'), method: 'POST', body }),
      invalidatesTags: ['MonthClosing'],
    }),
  }),
})

export const { useGetMonthClosingQuery, useCloseMonthMutation, useReopenMonthMutation } = monthClosingApi
