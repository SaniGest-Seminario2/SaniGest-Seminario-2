import { baseApi } from '@/shared/api'
import type { MyCompanyBody, MyInvitationBody, UserBody } from '@/shared/types/session'

export const sessionApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Idempotent: it is called on each startup to create or synchronize the profile from the JWT. 409 = email in use. */
    bootstrapMe: build.mutation<UserBody, void>({
      query: () => ({ url: '/users/me/bootstrap', method: 'POST' }),
      invalidatesTags: ['Me'],
    }),
    getMe: build.query<UserBody, void>({
      query: () => '/users/me',
      providesTags: ['Me'],
    }),
    getMyCompanies: build.query<MyCompanyBody[], void>({
      query: () => '/users/me/companies',
      providesTags: ['MyCompanies'],
    }),
    getMyInvitations: build.query<MyInvitationBody[], void>({
      query: () => '/users/me/invitations',
      providesTags: ['MyInvitations'],
    }),
  }),
})

export const { useBootstrapMeMutation, useGetMeQuery, useGetMyCompaniesQuery, useGetMyInvitationsQuery } = sessionApi
