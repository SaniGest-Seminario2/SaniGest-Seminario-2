import type { PlanCode, SubscriptionStatus } from '@/types/subscription'
import { baseApi } from '@/apis/client'
import type { Page } from '@/types/api'
import type {
  PlatformAccessEntry, PlatformCompany, PlatformCompanyDetail, PlatformPayment, PlatformSummary, SubscriptionSituation,
} from '@/types/platform'

type PageParams = { page?: number; size?: number }
type CompaniesParams = PageParams & { q?: string; status?: SubscriptionStatus; plan?: PlanCode; situation?: SubscriptionSituation }
type PaymentsParams = PageParams & { result?: 'APPROVED' | 'DECLINED' }

const withoutEmptyParams = (params: Record<string, unknown>) =>
  Object.fromEntries(Object.entries(params).filter(([, value]) => value !== undefined && value !== '' && value !== 0))

/** Contract: the backend's docs/platform-panel.md. */
export const platformApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getPlatformSummary: build.query<PlatformSummary, void>({ query: () => '/platform/summary' }),
    getPlatformCompanies: build.query<Page<PlatformCompany>, CompaniesParams>({
      query: (params) => ({ url: '/platform/companies', params: withoutEmptyParams(params) }),
    }),
    /** It leaves a record of who opened it and why: that is why it is not a query that repeats on its own. */
    openPlatformCompany: build.mutation<PlatformCompanyDetail, { companyId: number; reason: string }>({
      query: ({ companyId, reason }) => ({ url: `/platform/companies/${companyId}/open`, method: 'POST', body: { reason } }),
    }),
    /** Gives or removes Pro at no cost; it returns the updated record. */
    setComplimentaryPlan: build.mutation<PlatformCompanyDetail, { companyId: number; complimentary: boolean; reason: string }>({
      query: ({ companyId, ...body }) => ({ url: `/platform/companies/${companyId}/complimentary`, method: 'PUT', body }),
    }),
    /** `endsOn`: YYYY-MM-DD, that day included. */
    extendTrial: build.mutation<PlatformCompanyDetail, { companyId: number; endsOn: string; reason: string }>({
      query: ({ companyId, ...body }) => ({ url: `/platform/companies/${companyId}/trial`, method: 'PUT', body }),
    }),
    setSuspension: build.mutation<PlatformCompanyDetail, { companyId: number; suspended: boolean; reason: string }>({
      query: ({ companyId, ...body }) => ({ url: `/platform/companies/${companyId}/suspension`, method: 'PUT', body }),
    }),
    getPlatformPayments: build.query<Page<PlatformPayment>, PaymentsParams>({
      query: (params) => ({ url: '/platform/payments', params: withoutEmptyParams(params) }),
    }),
    getPlatformAccesses: build.query<Page<PlatformAccessEntry>, PageParams>({
      query: (params) => ({ url: '/platform/accesses', params: withoutEmptyParams(params) }),
    }),
  }),
})

export const {
  useGetPlatformSummaryQuery, useGetPlatformCompaniesQuery, useOpenPlatformCompanyMutation, useGetPlatformPaymentsQuery,
  useGetPlatformAccessesQuery, useSetComplimentaryPlanMutation, useExtendTrialMutation, useSetSuspensionMutation,
} = platformApi
