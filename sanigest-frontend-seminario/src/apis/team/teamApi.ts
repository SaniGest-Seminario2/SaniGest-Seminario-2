import { baseApi, companyPath } from '@/apis/client'
import type { Page } from '@/types/api'
import type { CompanyBody } from '@/types/company'
import type { Role } from '@/types/membership'
import type { MembersQuery, MembershipBody, OwnershipTransferBody } from '@/types/team'

type MemberRef = { companyId: number; userId: string }

const memberPath = ({ companyId, userId }: MemberRef, suffix = '') =>
  companyPath(companyId, `/members/${encodeURIComponent(userId)}${suffix}`)

/**
 * No mutation is retried: after a 504 the change may have been committed (see `isUncertainWrite`). The member
 * ones invalidate `Member`; the transfer also `Company` and `Permissions`, because the actor goes from OWNER to
 * ADMIN.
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
      query: ({ companyId, page, size, status, role, q: searchText }) => ({
        url: companyPath(companyId, '/members'),
        // Without `status`, the backend returns ACTIVE and SUSPENDED. `q` searches in first name, last name and email.
        params: { page, size, ...(status ? { status } : {}), ...(role ? { role } : {}), ...(searchText ? { q: searchText } : {}) },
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
    /** Soft delete (INACTIVE) and idempotent: a new invitation is needed to come back. */
    removeMember: build.mutation<MembershipBody, MemberRef>({
      query: (ref) => ({ url: memberPath(ref), method: 'DELETE' }),
      invalidatesTags: ['Member'],
    }),
    /** It is neither idempotent nor retried: after a 504, repeating it would give 409 if the first one was committed. */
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
