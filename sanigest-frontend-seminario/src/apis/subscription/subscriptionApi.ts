import { baseApi, companyPath } from '@/apis/client'
import type { CheckoutBody, ConfirmationBody, InvoiceUsage, PlanCode, SubscriptionBody } from '@/types/subscription'

/** Contract: the backend's docs/subscriptions.md. Paying changes the permissions: the company stops being read-only. */
export const subscriptionApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getSubscription: build.query<SubscriptionBody, number>({
      query: (companyId) => companyPath(companyId, '/subscription'),
      providesTags: ['Subscription'],
    }),
    /** Invoices issued this month and the ones the plan includes (`max: null` = without a limit). It requires `SALES_READ`. */
    getInvoiceUsage: build.query<InvoiceUsage, number>({
      query: (companyId) => companyPath(companyId, '/invoices/usage'),
      providesTags: ['Invoice', 'Subscription'],
    }),
    startCheckout: build.mutation<CheckoutBody, { companyId: number; plan: PlanCode }>({
      query: ({ companyId, plan }) => ({
        url: companyPath(companyId, '/subscription/checkouts'), method: 'POST', body: { plan },
      }),
    }),
    confirmCheckout: build.mutation<ConfirmationBody, { companyId: number; checkoutId: string; result: string }>({
      query: ({ companyId, checkoutId, result }) => ({
        url: companyPath(companyId, `/subscription/checkouts/${checkoutId}/confirm`), method: 'POST', body: { result },
      }),
      invalidatesTags: ['Subscription', 'Permissions'],
    }),
    /** SaniGest receives it by email and replies to that of whoever writes. */
    contactSupport: build.mutation<unknown, { companyId: number; message: string }>({
      query: ({ companyId, message }) => ({
        url: companyPath(companyId, '/subscription/support'), method: 'POST', body: { message },
      }),
    }),
    updateRenewal: build.mutation<SubscriptionBody, { companyId: number; autoRenew: boolean; plan: PlanCode }>({
      query: ({ companyId, autoRenew, plan }) => ({
        url: companyPath(companyId, '/subscription/renewal'), method: 'PUT', body: { autoRenew, plan },
      }),
      invalidatesTags: ['Subscription'],
    }),
  }),
})

export const {
  useGetInvoiceUsageQuery, useGetSubscriptionQuery, useStartCheckoutMutation, useConfirmCheckoutMutation, useUpdateRenewalMutation, useContactSupportMutation,
} = subscriptionApi
