import { baseApi, companyPath, type Page } from '@/shared/api'
import type { InvitationDetailBody, InvitationsQuery } from '../model/types'

type InvitationRef = { companyId: number; invitationId: string }

const invitationPath = ({ companyId, invitationId }: InvitationRef, suffix = '') =>
  companyPath(companyId, `/invitations/${encodeURIComponent(invitationId)}${suffix}`)

/**
 * Invitaciones de la empresa. Ninguna mutación se reintenta: reenviar rota el token y gasta un reenvío; revocar es
 * idempotente, pero el reintento lo decide el usuario.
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
    /** 202: rota el token (el enlace anterior deja de funcionar) y renueva la vigencia a 48 h. */
    resendInvitation: build.mutation<InvitationDetailBody, InvitationRef>({
      query: (ref) => ({ url: invitationPath(ref, '/resend'), method: 'POST' }),
      invalidatesTags: ['Invitation'],
    }),
  }),
})

export const {
  useGetInvitationsQuery, useGetInvitationQuery, useRevokeInvitationMutation, useResendInvitationMutation,
} = companyInvitationsApi
