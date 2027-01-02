import { baseApi, companyPath } from '@/apis/client'
import type { Page } from '@/types/api'
import type { InvitationDetailBody, InvitationsQuery } from '@/types/team'

type InvitationRef = { companyId: number; invitationId: string }

const invitationPath = ({ companyId, invitationId }: InvitationRef, suffix = '') =>
  companyPath(companyId, `/invitations/${encodeURIComponent(invitationId)}${suffix}`)

/**
 * The company's invitations. No mutation is retried: resending rotates the token and uses up a resend; revoking is
 * idempotent, but the user decides the retry.
 */
export const companyInvitationsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getInvitations: build.query<Page<InvitationDetailBody>, InvitationsQuery>({
      query: ({ companyId, page, size, status, role, email, sort }) => ({
        url: companyPath(companyId, '/invitations'),
        params: {
          page, size, sort: sort ?? 'createdAt,desc',
          ...(status ? { status } : {}), ...(role ? { role } : {}), ...(email ? { email } : {}),
        },
      }),
      providesTags: ['Invitation'],
    }),
    getInvitation: build.query<InvitationDetailBody, InvitationRef>({
      query: (ref) => invitationPath(ref),
      providesTags: ['Invitation'],
    }),
    revokeInvitation: build.mutation<InvitationDetailBody, InvitationRef>({
      query: (ref) => ({ url: invitationPath(ref, '/revoke'), method: 'POST' }),
      invalidatesTags: ['Invitation'],
    }),
    /** 202: it rotates the token (the previous link stops working) and renews the validity to 48 h. */
    resendInvitation: build.mutation<InvitationDetailBody, InvitationRef>({
      query: (ref) => ({ url: invitationPath(ref, '/resend'), method: 'POST' }),
      invalidatesTags: ['Invitation'],
    }),
  }),
})

export const {
  useGetInvitationsQuery, useGetInvitationQuery, useRevokeInvitationMutation, useResendInvitationMutation,
} = companyInvitationsApi
