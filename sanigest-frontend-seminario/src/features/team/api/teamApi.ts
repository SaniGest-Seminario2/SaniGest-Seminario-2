import { baseApi, companyPath, type Page } from '@/shared/api'
import type { CompanyBody } from '@/shared/types/company'
import type { Role } from '@/shared/types/session'
import type { MembersQuery, MembershipBody, OwnershipTransferBody } from '../model/types'

type MemberRef = { companyId: number; userId: string }

const memberPath = ({ companyId, userId }: MemberRef, suffix = '') =>
  companyPath(companyId, `/members/${encodeURIComponent(userId)}${suffix}`)

/**
 * Ninguna mutación se reintenta: tras un 504 el cambio pudo confirmarse (ver `isUncertainWrite`). Las de miembros
 * invalidan `Member`; la transferencia además `Company` y `Permissions`, porque el actor pasa de OWNER a ADMIN.
 */
export const teamApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    getCompany: build.query<CompanyBody, number>({
      query: (companyId) => companyPath(companyId, ''),
      providesTags: ['Company'],
    }),
    getMyMembership: build.query<MembershipBody, number>({
      query: (companyId) => companyPath(companyId, '/members/me'),
      providesTags: ['Member'],
    }),
    getMembers: build.query<Page<MembershipBody>, MembersQuery>({
      query: ({ companyId, page, size, status, role, q }) => ({
        url: companyPath(companyId, '/members'),
        // Sin `status`, el backend devuelve ACTIVE y SUSPENDED. `q` busca en nombre, apellido y correo.
        params: { page, size, ...(status ? { status } : {}), ...(role ? { role } : {}), ...(q ? { q } : {}) },
      }),
      providesTags: ['Member'],
    }),
    getMember: build.query<MembershipBody, MemberRef>({
      query: (ref) => memberPath(ref),
      providesTags: ['Member'],
    }),
    changeMemberRole: build.mutation<MembershipBody, MemberRef & { role: Role }>({
      query: ({ role, ...ref }) => ({ url: memberPath(ref, '/role'), method: 'PATCH', body: { role } }),
      invalidatesTags: ['Member'],
    }),
    suspendMember: build.mutation<MembershipBody, MemberRef>({
      query: (ref) => ({ url: memberPath(ref, '/suspend'), method: 'POST' }),
      invalidatesTags: ['Member'],
    }),
    reactivateMember: build.mutation<MembershipBody, MemberRef>({
      query: (ref) => ({ url: memberPath(ref, '/reactivate'), method: 'POST' }),
      invalidatesTags: ['Member'],
    }),
    /** Baja lógica (INACTIVE) e idempotente: para volver hace falta una invitación nueva. */
    removeMember: build.mutation<MembershipBody, MemberRef>({
      query: (ref) => ({ url: memberPath(ref), method: 'DELETE' }),
      invalidatesTags: ['Member'],
    }),
    /** No es idempotente ni se reintenta: tras un 504 repetirla daría 409 si la primera se confirmó. */
    createInvitation: build.mutation<unknown, { companyId: number; email: string; role: Role }>({
      query: ({ companyId, email, role }) => ({ url: companyPath(companyId, '/invitations'), method: 'POST', body: { email, role } }),
      invalidatesTags: ['Invitation'],
    }),
    transferOwnership: build.mutation<OwnershipTransferBody, { companyId: number; newOwnerUserId: string }>({
      query: ({ companyId, newOwnerUserId }) => ({
        url: companyPath(companyId, '/transfer-ownership'),
        method: 'POST',
        body: { newOwnerUserId },
      }),
      invalidatesTags: ['Member', 'Company', 'Permissions'],
    }),
  }),
})

export const {
  useGetCompanyQuery, useGetMyMembershipQuery, useGetMembersQuery, useGetMemberQuery, useChangeMemberRoleMutation,
  useSuspendMemberMutation, useReactivateMemberMutation, useRemoveMemberMutation, useTransferOwnershipMutation,
  useCreateInvitationMutation,
} = teamApi
