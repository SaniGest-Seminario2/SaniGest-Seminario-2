import { baseApi } from '@/shared/api'
import type { UserBody } from '@/shared/types/session'

export const profileApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    /** Only what is sent changes (the backend's docs/user-profile.md); `phone: null` removes the phone number
     * and `locale: null` goes back to the company's language. */
    updateMe: build.mutation<UserBody, { phone?: string | null; locale?: string | null }>({
      query: (body) => ({ url: '/users/me', method: 'PATCH', body }),
      invalidatesTags: (_result, error) => (error ? [] : ['Me']),
    }),
    /** A 400 on `currentPassword` is a wrong password; 429, too many attempts. It does not affect the open session. */
    changePassword: build.mutation<null, { currentPassword: string; newPassword: string }>({
      query: (body) => ({ url: '/users/me/password', method: 'POST', body }),
    }),
  }),
})

export const { useChangePasswordMutation, useUpdateMeMutation } = profileApi
