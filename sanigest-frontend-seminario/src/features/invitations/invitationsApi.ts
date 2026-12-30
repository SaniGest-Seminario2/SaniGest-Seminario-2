import { baseApi } from '@/shared/api'
import type { AcceptedInvitationBody, DeclinedInvitationBody } from '@/shared/types/session'

export const invitationsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /**
     * The token goes only in the body of a POST: never in the URL, the query or headers (it would stay in logs and
     * in the history). Without a token ("mis invitaciones") the verified email authorizes. Idempotent for the same
     * user.
     */
    acceptInvitation: build.mutation<AcceptedInvitationBody, { invitationId: string; token?: string }>({
      query: ({ invitationId, token }) => ({
        url: `/invitations/${encodeURIComponent(invitationId)}/accept`,
        method: 'POST',
        body: token === undefined ? {} : { token },
      }),
      invalidatesTags: ['MyCompanies', 'MyInvitations'],
    }),
    /** Without a body or token: the backend identifies the recipient by their verified email. Idempotent. */
    declineInvitation: build.mutation<DeclinedInvitationBody, string>({
      query: (invitationId) => ({ url: `/invitations/${encodeURIComponent(invitationId)}/decline`, method: 'POST' }),
      invalidatesTags: ['MyInvitations'],
    }),
  }),
})

export const { useAcceptInvitationMutation, useDeclineInvitationMutation } = invitationsApi
