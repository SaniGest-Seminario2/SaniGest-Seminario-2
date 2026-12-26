import { baseApi, companyPath } from '@/shared/api'
import type { MonthClosing } from '../model/monthClosing'

/** Cierre de mes (docs/month-close.md del backend). */
export const monthClosingApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getMonthClosing: build.query<MonthClosing, { companyId: number }>({
      query: ({ companyId }) => companyPath(companyId, '/month-closing'),
      providesTags: ['MonthClosing'],
    }),
    // También tras un error: un 409 o un 504 significan que lo que se ve puede no ser lo vigente.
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
