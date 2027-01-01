import type { CashSession } from '@/types/cashSession'
import { baseApi, companyPath } from '@/apis/client'
import { isApiError } from '@/errors/apiError'

/** The 404 of `GET /current`: the user has no open shift. It is the register being closed, not an error. */
const isNoOpenSession = (error: unknown) => isApiError(error) && error.status === 404

/** The open cash shift of whoever is working (billing-service; the backend's docs/cash-api.md). Any cash collection counts in it. */
export const currentSessionApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** The user's open shift; `null` if they have none (404). */
    getCurrentSession: build.query<CashSession | null, { companyId: number }>({
      async queryFn({ companyId }, _api, _extra, baseQuery) {
        const result = await baseQuery(companyPath(companyId, '/cash-sessions/current'))
        if (result.error && isNoOpenSession(result.error)) return { data: null }
        return result.error ? { error: result.error } : { data: result.data as CashSession }
      },
      providesTags: ['CashSession'],
    }),
  }),
})

export const { useGetCurrentSessionQuery } = currentSessionApi
