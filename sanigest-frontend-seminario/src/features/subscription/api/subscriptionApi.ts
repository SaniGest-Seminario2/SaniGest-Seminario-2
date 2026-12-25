import { baseApi, companyPath } from '@/shared/api'
import type { CheckoutBody, ConfirmationBody, PlanCode, SubscriptionBody } from '../model/types'

/** Contrato: docs/subscriptions.md del backend. Pagar cambia los permisos: la empresa sale de solo lectura. */
export const subscriptionApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getSubscription: build.query<SubscriptionBody, number>({
      query: (companyId) => companyPath(companyId, '/subscription'),
      providesTags: ['Subscription'],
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
    /** SaniGest lo recibe por correo y responde al de quien escribe. */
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
  useGetSubscriptionQuery, useStartCheckoutMutation, useConfirmCheckoutMutation, useUpdateRenewalMutation, useContactSupportMutation,
} = subscriptionApi
