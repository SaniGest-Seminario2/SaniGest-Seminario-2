import { baseApi } from '@/shared/api'
import type { AcceptedInvitationBody, DeclinedInvitationBody } from '@/shared/types/session'

export const invitationsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /**
     * El token va solo en el cuerpo de un POST: nunca en la URL, el query ni headers (quedaría en logs y en el
     * historial). Sin token ("mis invitaciones") autoriza el correo verificado. Idempotente para el mismo usuario.
     */
    acceptInvitation: build.mutation<AcceptedInvitationBody, { invitationId: string; token?: string }>({
      query: ({ invitationId, token }) => ({
        url: `/invitations/${encodeURIComponent(invitationId)}/accept`,
        method: 'POST',
        body: token === undefined ? {} : { token },
      }),
      invalidatesTags: ['MyCompanies', 'MyInvitations'],
    }),
    /** Sin cuerpo ni token: el backend identifica al destinatario por su correo verificado. Idempotente. */
    declineInvitation: build.mutation<DeclinedInvitationBody, string>({
      query: (invitationId) => ({ url: `/invitations/${encodeURIComponent(invitationId)}/decline`, method: 'POST' }),
      invalidatesTags: ['MyInvitations'],
    }),
  }),
})

export const { useAcceptInvitationMutation, useDeclineInvitationMutation } = invitationsApi
